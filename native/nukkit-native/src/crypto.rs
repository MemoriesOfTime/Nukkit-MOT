//! Hardware-accelerated fused Bedrock packet encryption & decryption:
//! SHA-256(counter_le64 || plaintext || key_32)[0..8] + AES-256-CTR (or AES-256-CFB8)
//! executed IN-PLACE directly on Netty Direct ByteBuf memory with zero intermediate heap copies.

use aes::Aes256;
use cipher::{BlockEncrypt, KeyInit, KeyIvInit, StreamCipher};
use p384::ecdsa::signature::{Signer, Verifier};
use p384::ecdsa::{Signature as P384Signature, SigningKey as P384SigningKey, VerifyingKey as P384VerifyingKey};
use sha2::{Digest, Sha256};

pub const ERR_INVALID_ARG: i32 = -1;
pub const ERR_INSUFFICIENT_SPACE: i32 = -2;
pub const ERR_COMPRESS_FAILED: i32 = -4;
pub const ERR_WRONG_DIRECTION: i32 = -5;

pub const DEC_STATUS_DECOMPRESSED: i32 = 0;
pub const DEC_STATUS_BAD_CHECKSUM: i32 = 1;
pub const DEC_STATUS_FALLBACK_INPLACE: i32 = 2;

/// Maximum single-block RFC 1951 §3.2.4 stored-block payload matching `ZlibThreadLocal`.
const MAX_RAW_STORED_BLOCK_LENGTH: usize = 32763;

type Aes256Ctr = ctr::Ctr128BE<Aes256>;

struct Cfb8State {
    aes: Aes256,
    iv: [u8; 16],
}

impl Cfb8State {
    fn new(key: &[u8; 32], iv: [u8; 16]) -> Self {
        Self {
            aes: Aes256::new(key.into()),
            iv,
        }
    }

    fn encrypt(&mut self, buf: &mut [u8]) {
        for b in buf.iter_mut() {
            let mut block = self.iv.into();
            self.aes.encrypt_block(&mut block);
            let ct = *b ^ block[0];
            *b = ct;
            self.iv.copy_within(1..16, 0);
            self.iv[15] = ct;
        }
    }

    fn decrypt(&mut self, buf: &mut [u8]) {
        for b in buf.iter_mut() {
            let mut block = self.iv.into();
            self.aes.encrypt_block(&mut block);
            let ct = *b;
            *b = ct ^ block[0];
            self.iv.copy_within(1..16, 0);
            self.iv[15] = ct;
        }
    }
}

enum CipherMode {
    Ctr(Aes256Ctr),
    Cfb8Enc(Cfb8State),
    Cfb8Dec(Cfb8State),
}

pub struct BedrockCipherSession {
    key: [u8; 32],
    encrypt: bool,
    mode: CipherMode,
}

ffi_export! { std::ptr::null_mut();
/// Allocates a stateful Bedrock stream cipher handle.
/// `use_ctr`: 1 = AES-256-CTR (IV = key[0..12] || 0,0,0,2), 0 = AES-256-CFB8 (IV = key[0..16]).
/// `encrypt`: 1 = encrypt, 0 = decrypt.
/// Returns opaque pointer handle, or null on invalid arguments.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_cipher_create(
    key_ptr: *const u8,
    key_len: i32,
    use_ctr: i32,
    encrypt: i32,
) -> *mut BedrockCipherSession {
    if key_ptr.is_null() || key_len != 32 {
        return std::ptr::null_mut();
    }
    let mut key = [0u8; 32];
    unsafe {
        std::ptr::copy_nonoverlapping(key_ptr, key.as_mut_ptr(), 32);
    }
    let mode = if use_ctr != 0 {
        let mut iv = [0u8; 16];
        iv[..12].copy_from_slice(&key[..12]);
        iv[15] = 2;
        CipherMode::Ctr(Aes256Ctr::new(&key.into(), &iv.into()))
    } else {
        let mut iv = [0u8; 16];
        iv.copy_from_slice(&key[..16]);
        if encrypt != 0 {
            CipherMode::Cfb8Enc(Cfb8State::new(&key, iv))
        } else {
            CipherMode::Cfb8Dec(Cfb8State::new(&key, iv))
        }
    };
    Box::into_raw(Box::new(BedrockCipherSession {
        key,
        encrypt: encrypt != 0,
        mode,
    }))
}
}

ffi_export! { ();
/// Frees a handle created by `nukkit_cipher_create`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_cipher_destroy(handle: *mut BedrockCipherSession) {
    if !handle.is_null() {
        unsafe {
            drop(Box::from_raw(handle));
        }
    }
}
}

ffi_export! { -1;
/// Fused in-place SHA-256 trailer computation + AES-256-CTR/CFB8 encryption.
/// `buf_ptr` must have at least `plaintext_len + 8` writable bytes; plaintext occupies `[0..plaintext_len]`.
/// Writes 8-byte checksum at `[plaintext_len..plaintext_len+8]` and encrypts `[0..plaintext_len+8]` in place.
/// Returns 0 on success, negative on error.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_cipher_encrypt_fused(
    handle: *mut BedrockCipherSession,
    buf_ptr: *mut u8,
    plaintext_len: i32,
    counter: i64,
) -> i32 {
    if handle.is_null() || buf_ptr.is_null() || plaintext_len < 0 {
        return ERR_INVALID_ARG;
    }
    let session = unsafe { &mut *handle };
    if !session.encrypt {
        return ERR_WRONG_DIRECTION;
    }
    let pt_len = plaintext_len as usize;
    let total = unsafe { std::slice::from_raw_parts_mut(buf_ptr, pt_len + 8) };

    // 1. Compute SHA-256(counter_le64 || plaintext || key_32)[0..8]
    let mut hasher = Sha256::new();
    hasher.update(counter.to_le_bytes());
    hasher.update(&total[..pt_len]);
    hasher.update(session.key);
    let digest = hasher.finalize();
    total[pt_len..pt_len + 8].copy_from_slice(&digest[..8]);

    // 2. Encrypt plaintext + 8-byte trailer in place
    match &mut session.mode {
        CipherMode::Ctr(c) => {
            if c.try_apply_keystream(total).is_err() {
                return ERR_COMPRESS_FAILED;
            }
        }
        CipherMode::Cfb8Enc(c) => c.encrypt(total),
        CipherMode::Cfb8Dec(_) => unreachable!(),
    }
    0
}
}

ffi_export! { -1;
/// Fused single-call outbound framing (`0xFE` + optional compression prefix), compression
/// (RFC 1951 raw deflate / stored block or RFC 1950 zlib), SHA-256 checksum trailer, and
/// in-place AES-256-CTR/CFB8 encryption directly into a destination direct buffer.
///
/// Cipher state is guaranteed UNTOUCHED on any negative return code (`ERR_INVALID_ARG` = -1,
/// `ERR_INSUFFICIENT_SPACE` = -2, `ERR_COMPRESS_FAILED` = -4, `ERR_WRONG_DIRECTION` = -5),
/// allowing safe fallback without stream desynchronization.
///
/// Returns total wire frame length (`>= 1 + (prefix >= 0) + 1 + 8`) on success.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_cipher_compress_encrypt(
    handle: *mut BedrockCipherSession,
    hdr_ptr: *const u8,
    hdr_len: i32,
    src_ptr: *const u8,
    src_len: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
    level: i32,
    format: i32,
    prefix: i32,
    counter: i64,
) -> i32 {
    if handle.is_null()
        || dst_ptr.is_null()
        || hdr_len < 0
        || src_len < 0
        || dst_cap <= 0
        || (hdr_len > 0 && hdr_ptr.is_null())
        || (src_len > 0 && src_ptr.is_null())
        || prefix < -1
        || prefix > 255
        || !matches!(format, 0 | 1 | 3 | 0xFF)
    {
        return ERR_INVALID_ARG;
    }
    if format == 1 && prefix >= 0 {
        return ERR_INVALID_ARG;
    }
    let session = unsafe { &mut *handle };
    if !session.encrypt {
        return ERR_WRONG_DIRECTION;
    }

    let comp_off = if prefix >= 0 { 2usize } else { 1usize };
    let cap = dst_cap as usize;
    if cap <= comp_off + 8 {
        return ERR_INSUFFICIENT_SPACE;
    }
    let max_comp_cap = cap - comp_off - 8;

    let hdr = if hdr_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(hdr_ptr, hdr_len as usize) }
    };
    let src = if src_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(src_ptr, src_len as usize) }
    };
    let total_in = match hdr.len().checked_add(src.len()) {
        Some(v) => v,
        None => return ERR_INVALID_ARG,
    };
    let dst = unsafe { std::slice::from_raw_parts_mut(dst_ptr, cap) };

    // Step 1: Compress (or emit RFC 1951 final stored block / raw uncompressed payload)
    // BEFORE touching cipher keystream state.
    let comp_len = if format == 0xFF {
        if max_comp_cap < total_in {
            return ERR_INSUFFICIENT_SPACE;
        }
        let out = &mut dst[comp_off..comp_off + total_in];
        if !hdr.is_empty() {
            out[..hdr.len()].copy_from_slice(hdr);
        }
        if !src.is_empty() {
            out[hdr.len()..total_in].copy_from_slice(src);
        }
        total_in
    } else if format == 3 {
        match crate::zlib::compress_slices_into(hdr, src, &mut dst[comp_off..comp_off + max_comp_cap], 1, 3) {
            Ok(n) => n,
            Err(code) => return code,
        }
    } else if level == 0 {
        if format != 0 || total_in == 0 || total_in > MAX_RAW_STORED_BLOCK_LENGTH {
            return ERR_INVALID_ARG;
        }
        let needed = 5 + total_in;
        if max_comp_cap < needed {
            return ERR_INSUFFICIENT_SPACE;
        }
        let out = &mut dst[comp_off..comp_off + needed];
        out[0] = 0x01;
        out[1] = (total_in & 0xFF) as u8;
        out[2] = ((total_in >> 8) & 0xFF) as u8;
        let nlen = !total_in;
        out[3] = (nlen & 0xFF) as u8;
        out[4] = ((nlen >> 8) & 0xFF) as u8;
        if !hdr.is_empty() {
            out[5..5 + hdr.len()].copy_from_slice(hdr);
        }
        if !src.is_empty() {
            out[5 + hdr.len()..5 + total_in].copy_from_slice(src);
        }
        needed
    } else if level >= -1 && level <= 9 {
        match crate::zlib::compress_slices_into(hdr, src, &mut dst[comp_off..comp_off + max_comp_cap], level, format) {
            Ok(n) => n,
            Err(code) => return code,
        }
    } else {
        return ERR_INVALID_ARG;
    };

    // Step 2: Frame header byte(s) (`0xFE` is excluded from checksum and encryption).
    dst[0] = 0xFE;
    if prefix >= 0 {
        dst[1] = prefix as u8;
    }
    let pt_end = comp_off + comp_len;
    let frame_end = pt_end + 8;

    // Step 3: Compute SHA-256(counter_le64 || dst[1..pt_end] || key_32)[0..8].
    let mut hasher = Sha256::new();
    hasher.update(counter.to_le_bytes());
    hasher.update(&dst[1..pt_end]);
    hasher.update(session.key);
    let digest = hasher.finalize();
    dst[pt_end..frame_end].copy_from_slice(&digest[..8]);

    // Step 4: Encrypt dst[1..frame_end] in place.
    // Validate keystream capacity / apply without panicking (`panic = "abort"` safe).
    let enc_slice = &mut dst[1..frame_end];
    match &mut session.mode {
        CipherMode::Ctr(c) => {
            if c.try_apply_keystream(enc_slice).is_err() {
                return ERR_COMPRESS_FAILED;
            }
        }
        CipherMode::Cfb8Enc(c) => c.encrypt(enc_slice),
        CipherMode::Cfb8Dec(_) => unreachable!(),
    }

    i32::try_from(frame_end).unwrap_or(ERR_COMPRESS_FAILED)
}
}

ffi_export! { -1;
/// Fused in-place AES-256-CTR/CFB8 decryption + SHA-256 trailer verification.
/// `buf_ptr` holds `total_len` encrypted bytes (must be >= 8; plaintext is `total_len - 8`).
/// Returns 0 if decrypted and trailer matches, 1 if checksum mismatch, negative on error.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_cipher_decrypt_verify_fused(
    handle: *mut BedrockCipherSession,
    buf_ptr: *mut u8,
    total_len: i32,
    counter: i64,
) -> i32 {
    if handle.is_null() || buf_ptr.is_null() || total_len < 8 {
        return ERR_INVALID_ARG;
    }
    let session = unsafe { &mut *handle };
    if session.encrypt {
        return ERR_WRONG_DIRECTION;
    }
    let len = total_len as usize;
    let pt_len = len - 8;
    let buf = unsafe { std::slice::from_raw_parts_mut(buf_ptr, len) };

    match &mut session.mode {
        CipherMode::Ctr(c) => {
            if c.try_apply_keystream(buf).is_err() {
                return ERR_COMPRESS_FAILED;
            }
        }
        CipherMode::Cfb8Dec(c) => c.decrypt(buf),
        CipherMode::Cfb8Enc(_) => unreachable!(),
    }

    let mut hasher = Sha256::new();
    hasher.update(counter.to_le_bytes());
    hasher.update(&buf[..pt_len]);
    hasher.update(session.key);
    let digest = hasher.finalize();

    // Constant-time 8-byte comparison
    let mut diff = 0u8;
    for i in 0..8 {
        diff |= buf[pt_len + i] ^ digest[i];
    }
    if diff == 0 { 0 } else { 1 }
}
}

ffi_export! { -1;
/// Single-call fused inbound AES-256-CTR/CFB8 in-place decryption + SHA-256 trailer verification
/// + optional prefix dispatch (`0x00` ZLIB/ZLIB_RAW, `0xFF` NONE) + `libdeflate` decompression.
///
/// Contract:
/// - Any negative return (`ERR_INVALID_ARG = -1`, `ERR_COMPRESS_FAILED = -4`, `ERR_WRONG_DIRECTION = -5`)
///   leaves cipher keystream/IV state UNTOUCHED (no bytes decrypted).
/// - Any non-negative return (`>= 0`) means `buf[0..total_len]` was decrypted in-place ONCE
///   (cipher state advanced by `total_len` bytes) and `out_status[0]` holds:
///   * `DEC_STATUS_DECOMPRESSED (0)`: checksum valid AND decompressed `ret` bytes (`>= 0`) written
///     to `dst[0..ret]`; `out_status[1]` holds resolved compression id (`0` = ZLIB_RAW, `1` = ZLIB, `255` = NONE).
///   * `DEC_STATUS_BAD_CHECKSUM (1)`: 8-byte SHA-256 trailer mismatch (`ret == 0`).
///   * `DEC_STATUS_FALLBACK_INPLACE (2)`: checksum valid, `buf[0..total_len - 8]` now contains verified
///     compressed plaintext, and caller should run its standard Java decode path on `buf` WITHOUT
///     decrypting a second time (used for Snappy `0x01`, payloads exceeding `dst_cap`, or malformed
///     deflate streams that require Java's exact exception/metric path).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_cipher_decrypt_verify_decompress(
    handle: *mut BedrockCipherSession,
    buf_ptr: *mut u8,
    total_len: i32,
    counter: i64,
    prefixed: i32,
    default_fmt: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
    out_status_ptr: *mut i32,
) -> i32 {
    if handle.is_null()
        || buf_ptr.is_null()
        || out_status_ptr.is_null()
        || total_len < 8
        || dst_cap < 0
        || (dst_cap > 0 && dst_ptr.is_null())
    {
        return ERR_INVALID_ARG;
    }
    let len = total_len as usize;
    let cap = dst_cap as usize;
    let buf_start = buf_ptr as usize;
    let buf_end = match buf_start.checked_add(len) {
        Some(v) => v,
        None => return ERR_INVALID_ARG,
    };
    let status_start = out_status_ptr as usize;
    let status_end = match status_start.checked_add(8) {
        Some(v) => v,
        None => return ERR_INVALID_ARG,
    };
    if buf_start < status_end && status_start < buf_end {
        return ERR_INVALID_ARG;
    }
    if cap > 0 {
        let dst_start = dst_ptr as usize;
        let dst_end = match dst_start.checked_add(cap) {
            Some(v) => v,
            None => return ERR_INVALID_ARG,
        };
        if (buf_start < dst_end && dst_start < buf_end)
            || (dst_start < status_end && status_start < dst_end)
        {
            return ERR_INVALID_ARG;
        }
    }

    let session = unsafe { &mut *handle };
    if session.encrypt {
        return ERR_WRONG_DIRECTION;
    }

    let pt_len = len - 8;
    let buf = unsafe { std::slice::from_raw_parts_mut(buf_ptr, len) };
    let out_status = unsafe { std::slice::from_raw_parts_mut(out_status_ptr, 2) };

    // 1. In-place decrypt
    match &mut session.mode {
        CipherMode::Ctr(c) => {
            if c.try_apply_keystream(buf).is_err() {
                return ERR_COMPRESS_FAILED;
            }
        }
        CipherMode::Cfb8Dec(c) => c.decrypt(buf),
        CipherMode::Cfb8Enc(_) => unreachable!(),
    }

    // 2. Constant-time SHA-256(counter_le64 || plaintext || key_32)[0..8] check
    let mut hasher = Sha256::new();
    hasher.update(counter.to_le_bytes());
    hasher.update(&buf[..pt_len]);
    hasher.update(session.key);
    let digest = hasher.finalize();

    let mut diff = 0u8;
    for i in 0..8 {
        diff |= buf[pt_len + i] ^ digest[i];
    }
    if diff != 0 {
        out_status[0] = DEC_STATUS_BAD_CHECKSUM;
        out_status[1] = 0;
        return 0;
    }

    let dst = if cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(dst_ptr, cap) }
    };

    // 3. Hot-cache prefix strip + libdeflate inflate
    if prefixed != 0 {
        if pt_len <= 1 {
            out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
            out_status[1] = 0;
            return 0;
        }
        let pfx = buf[0];
        let body = &buf[1..pt_len];
        match pfx {
            0x00 => {
                let fmt = if default_fmt == 1 { 1 } else { 0 };
                match crate::zlib::decompress_slice_into(body, dst, fmt) {
                    Ok(n) => match i32::try_from(n) {
                        Ok(ni) => {
                            out_status[0] = DEC_STATUS_DECOMPRESSED;
                            out_status[1] = fmt;
                            ni
                        }
                        Err(_) => {
                            out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                            out_status[1] = 0;
                            0
                        }
                    },
                    Err(_) => {
                        out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                        out_status[1] = 0;
                        0
                    }
                }
            }
            0x01 => match crate::zlib::decompress_slice_into(body, dst, 3) {
                Ok(n) => match i32::try_from(n) {
                    Ok(ni) => {
                        out_status[0] = DEC_STATUS_DECOMPRESSED;
                        out_status[1] = 3;
                        ni
                    }
                    Err(_) => {
                        out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                        out_status[1] = 0;
                        0
                    }
                },
                Err(_) => {
                    out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                    out_status[1] = 0;
                    0
                }
            },
            0xFF => {
                if body.len() <= dst.len() {
                    if let Ok(ni) = i32::try_from(body.len()) {
                        dst[..body.len()].copy_from_slice(body);
                        out_status[0] = DEC_STATUS_DECOMPRESSED;
                        out_status[1] = 0xFF;
                        return ni;
                    }
                }
                out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                out_status[1] = 0;
                0
            }
            _ => {
                out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                out_status[1] = 0;
                0
            }
        }
    } else {
        let body = &buf[..pt_len];
        match default_fmt {
            0 | 1 | 3 => match crate::zlib::decompress_slice_into(body, dst, default_fmt) {
                Ok(n) => match i32::try_from(n) {
                    Ok(ni) => {
                        out_status[0] = DEC_STATUS_DECOMPRESSED;
                        out_status[1] = default_fmt;
                        ni
                    }
                    Err(_) => {
                        out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                        out_status[1] = 0;
                        0
                    }
                },
                Err(_) => {
                    out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                    out_status[1] = 0;
                    0
                }
            },
            0xFF => {
                if body.len() <= dst.len() {
                    if let Ok(ni) = i32::try_from(body.len()) {
                        dst[..body.len()].copy_from_slice(body);
                        out_status[0] = DEC_STATUS_DECOMPRESSED;
                        out_status[1] = 0xFF;
                        return ni;
                    }
                }
                out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                out_status[1] = 0;
                0
            }
            _ => {
                out_status[0] = DEC_STATUS_FALLBACK_INPLACE;
                out_status[1] = 0;
                0
            }
        }
    }
}
}

ffi_export! { -1;
/// Zero-slice single-call fused inbound AES-256-CTR/CFB8 in-place decryption + 8-byte SHA-256
/// trailer verification + prefix/deflate/snappy decompression + post-login VarUInt batch frame
/// scanner (`out_quads4x[4*i .. 4*i + 4] = [frameStartAbs, bodyStartAbs, frameEndAbs, packetId]`).
///
/// `out_status3[0]` = `DEC_STATUS_*` (`0` decompressed, `1` bad checksum, `2` fallback in-place),
/// `out_status3[1]` = resolved compression format (`0` ZLIB_RAW, `1` ZLIB, `3` SNAPPY, `0xFF` NONE),
/// `out_status3[2]` = scanned packet count (`1..=max_packets` when `max_packets > 0` and all frames
/// are valid post-login VarUInt packets; `<= 0` when scanning is skipped or falls back to Java).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_cipher_decrypt_verify_decompress_scan(
    handle: *mut BedrockCipherSession,
    buf_base_ptr: *mut u8,
    buf_off: i32,
    total_len: i32,
    counter: i64,
    prefixed: i32,
    default_fmt: i32,
    dst_base_ptr: *mut u8,
    dst_off: i32,
    dst_cap: i32,
    max_packets: i32,
    out_quads4x_ptr: *mut i32,
    out_status3_ptr: *mut i32,
) -> i32 {
    if handle.is_null()
        || buf_base_ptr.is_null()
        || out_status3_ptr.is_null()
        || buf_off < 0
        || total_len < 8
        || dst_off < 0
        || dst_cap < 0
        || max_packets < 0
        || (dst_cap > 0 && dst_base_ptr.is_null())
        || (max_packets > 0 && out_quads4x_ptr.is_null())
    {
        return ERR_INVALID_ARG;
    }

    let b_off = buf_off as usize;
    let len = total_len as usize;
    let d_off = dst_off as usize;
    let cap = dst_cap as usize;
    let Some(dst_total_cap) = d_off.checked_add(cap) else {
        return ERR_INVALID_ARG;
    };
    if dst_total_cap > (i32::MAX as usize) {
        return ERR_INVALID_ARG;
    }

    let Some(buf_start) = (buf_base_ptr as usize).checked_add(b_off) else {
        return ERR_INVALID_ARG;
    };
    let Some(buf_end) = buf_start.checked_add(len) else {
        return ERR_INVALID_ARG;
    };
    let status_start = out_status3_ptr as usize;
    let Some(status_end) = status_start.checked_add(12) else {
        return ERR_INVALID_ARG;
    };
    if buf_start < status_end && status_start < buf_end {
        return ERR_INVALID_ARG;
    }

    let mut dst_range: Option<(usize, usize)> = None;
    if cap > 0 {
        let Some(ds) = (dst_base_ptr as usize).checked_add(d_off) else {
            return ERR_INVALID_ARG;
        };
        let Some(de) = ds.checked_add(cap) else {
            return ERR_INVALID_ARG;
        };
        if (buf_start < de && ds < buf_end) || (ds < status_end && status_start < de) {
            return ERR_INVALID_ARG;
        }
        dst_range = Some((ds, de));
    }

    let mut quads_ints = 0usize;
    if max_packets > 0 {
        let Some(qi) = (max_packets as usize).checked_mul(4) else {
            return ERR_INVALID_ARG;
        };
        let Some(qbytes) = qi.checked_mul(4) else {
            return ERR_INVALID_ARG;
        };
        let qs = out_quads4x_ptr as usize;
        let Some(qe) = qs.checked_add(qbytes) else {
            return ERR_INVALID_ARG;
        };
        if (buf_start < qe && qs < buf_end) || (qs < status_end && status_start < qe) {
            return ERR_INVALID_ARG;
        }
        if let Some((ds, de)) = dst_range
            && ds < qe
            && qs < de
        {
            return ERR_INVALID_ARG;
        }
        quads_ints = qi;
    }

    let session = unsafe { &mut *handle };
    if session.encrypt {
        return ERR_WRONG_DIRECTION;
    }

    let buf_ptr = unsafe { buf_base_ptr.add(b_off) };
    let dst_ptr = if cap > 0 {
        unsafe { dst_base_ptr.add(d_off) }
    } else {
        std::ptr::null_mut()
    };

    let mut status2 = [-1i32; 2];
    let dec_len = unsafe {
        nukkit_cipher_decrypt_verify_decompress(
            handle,
            buf_ptr,
            total_len,
            counter,
            prefixed,
            default_fmt,
            dst_ptr,
            dst_cap,
            status2.as_mut_ptr(),
        )
    };
    if dec_len < 0 {
        return dec_len;
    }

    let out_status3 = unsafe { std::slice::from_raw_parts_mut(out_status3_ptr, 3) };
    out_status3[0] = status2[0];
    out_status3[1] = status2[1];
    out_status3[2] = 0;

    if status2[0] == DEC_STATUS_DECOMPRESSED && max_packets > 0 && dec_len > 0 && cap > 0 {
        let dec_usize = dec_len as usize;
        let dst_full = unsafe { std::slice::from_raw_parts(dst_base_ptr, d_off + dec_usize) };
        let out_quads = unsafe { std::slice::from_raw_parts_mut(out_quads4x_ptr, quads_ints) };
        out_status3[2] = crate::network::scan_varuint_batch_slice(
            dst_full,
            d_off,
            dec_usize,
            max_packets as usize,
            out_quads,
        );
    }

    dec_len
}
}

ffi_export! { -1;
/// Zero-allocation NIST P-384 (`secp384r1`) + `SHA-384` JWS `ES384` signature verifier.
///
/// - `msg`: ASCII JWS signing input (`headerB64.payloadB64`), arbitrary length `>= 0`.
/// - `sig`: 96-byte IEEE P1363 `(R_48_BE || S_48_BE)` signature (`sig_len == 96`).
/// - `pub_sec1`: 97-byte SEC1 uncompressed public point `(0x04 || X_48_BE || Y_48_BE)` (`pub_len == 97`).
///
/// Returns `1` on valid signature, `0` on invalid signature, or `ERR_INVALID_ARG (-1)` if pointers,
/// lengths, or the SEC1 public key point are malformed (allowing callers to fall back cleanly).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_crypto_es384_verify(
    msg_base_ptr: *const u8,
    msg_off: i32,
    msg_len: i32,
    sig_base_ptr: *const u8,
    sig_off: i32,
    sig_len: i32,
    pub_base_ptr: *const u8,
    pub_off: i32,
    pub_len: i32,
) -> i32 {
    if sig_base_ptr.is_null()
        || pub_base_ptr.is_null()
        || msg_off < 0
        || msg_len < 0
        || (msg_len > 0 && msg_base_ptr.is_null())
        || sig_off < 0
        || sig_len != 96
        || pub_off < 0
        || pub_len != 97
    {
        return ERR_INVALID_ARG;
    }
    let Some(msg_end) = (msg_off as usize).checked_add(msg_len as usize) else {
        return ERR_INVALID_ARG;
    };
    let Some(sig_end) = (sig_off as usize).checked_add(96) else {
        return ERR_INVALID_ARG;
    };
    let Some(pub_end) = (pub_off as usize).checked_add(97) else {
        return ERR_INVALID_ARG;
    };

    let msg_bytes: &[u8] = if msg_len == 0 {
        &[]
    } else {
        let all = unsafe { std::slice::from_raw_parts(msg_base_ptr, msg_end) };
        &all[msg_off as usize..msg_end]
    };
    let sig_all = unsafe { std::slice::from_raw_parts(sig_base_ptr, sig_end) };
    let pub_all = unsafe { std::slice::from_raw_parts(pub_base_ptr, pub_end) };
    let sig_bytes = &sig_all[sig_off as usize..sig_end];
    let pub_bytes = &pub_all[pub_off as usize..pub_end];

    let Ok(vk) = P384VerifyingKey::from_sec1_bytes(pub_bytes) else {
        return ERR_INVALID_ARG;
    };
    let Ok(raw_sig) = P384Signature::from_slice(sig_bytes) else {
        return 0;
    };
    // Accept both standard low-S and high-S (`n - s`) NIST FIPS 186-4 / SunEC / Xbox Live signatures.
    let sig = raw_sig.normalize_s().unwrap_or(raw_sig);
    #[cfg(target_arch = "x86_64")]
    {
        if std::arch::is_x86_feature_detected!("avx2")
            && std::arch::is_x86_feature_detected!("bmi2")
            && std::arch::is_x86_feature_detected!("adx")
        {
            return if unsafe { es384_verify_x86_bmi2_adx(&vk, msg_bytes, &sig) } {
                1
            } else {
                0
            };
        }
    }
    if vk.verify(msg_bytes, &sig).is_ok() { 1 } else { 0 }
}
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi2,adx")]
unsafe fn es384_verify_x86_bmi2_adx(
    vk: &P384VerifyingKey,
    msg_bytes: &[u8],
    sig: &P384Signature,
) -> bool {
    vk.verify(msg_bytes, sig).is_ok()
}

ffi_export! { -1;
/// Deterministic RFC 6979 NIST P-384 (`secp384r1`) + `SHA-384` JWS `ES384` signer.
///
/// Writes 96-byte IEEE P1363 `(R_48_BE || S_48_BE)` signature to `out_sig96_ptr` and returns `0`
/// (or `ERR_INVALID_ARG = -1` on invalid arguments/scalar).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_crypto_es384_sign(
    msg_base_ptr: *const u8,
    msg_off: i32,
    msg_len: i32,
    priv48_ptr: *const u8,
    priv_len: i32,
    out_sig96_ptr: *mut u8,
) -> i32 {
    if priv48_ptr.is_null()
        || out_sig96_ptr.is_null()
        || msg_off < 0
        || msg_len < 0
        || (msg_len > 0 && msg_base_ptr.is_null())
        || priv_len != 48
    {
        return ERR_INVALID_ARG;
    }
    let Some(msg_end) = (msg_off as usize).checked_add(msg_len as usize) else {
        return ERR_INVALID_ARG;
    };
    let out_start = out_sig96_ptr as usize;
    let Some(out_end) = out_start.checked_add(96) else {
        return ERR_INVALID_ARG;
    };
    let priv_start = priv48_ptr as usize;
    let Some(priv_end) = priv_start.checked_add(48) else {
        return ERR_INVALID_ARG;
    };
    if priv_start < out_end && out_start < priv_end {
        return ERR_INVALID_ARG;
    }
    if msg_len > 0 {
        let Some(ms) = (msg_base_ptr as usize).checked_add(msg_off as usize) else {
            return ERR_INVALID_ARG;
        };
        let Some(me) = ms.checked_add(msg_len as usize) else {
            return ERR_INVALID_ARG;
        };
        if ms < out_end && out_start < me {
            return ERR_INVALID_ARG;
        }
    }

    let msg_bytes: &[u8] = if msg_len == 0 {
        &[]
    } else {
        let all = unsafe { std::slice::from_raw_parts(msg_base_ptr, msg_end) };
        &all[msg_off as usize..msg_end]
    };
    let priv_bytes = unsafe { std::slice::from_raw_parts(priv48_ptr, 48) };
    let Ok(sk) = P384SigningKey::from_slice(priv_bytes) else {
        return ERR_INVALID_ARG;
    };
    let sig: P384Signature = {
        #[cfg(target_arch = "x86_64")]
        {
            if std::arch::is_x86_feature_detected!("avx2")
                && std::arch::is_x86_feature_detected!("bmi2")
                && std::arch::is_x86_feature_detected!("adx")
            {
                unsafe { es384_sign_x86_bmi2_adx(&sk, msg_bytes) }
            } else {
                sk.sign(msg_bytes)
            }
        }
        #[cfg(not(target_arch = "x86_64"))]
        {
            sk.sign(msg_bytes)
        }
    };
    let sig_bytes = sig.to_bytes();
    let out_sig = unsafe { std::slice::from_raw_parts_mut(out_sig96_ptr, 96) };
    out_sig.copy_from_slice(sig_bytes.as_slice());
    0
}
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi2,adx")]
unsafe fn es384_sign_x86_bmi2_adx(sk: &P384SigningKey, msg_bytes: &[u8]) -> P384Signature {
    sk.sign(msg_bytes)
}

ffi_export! { -1;
/// Fused NIST P-384 (`secp384r1`) ECDH shared-secret agreement + `SHA-256(token || shared_secret_48)`
/// Bedrock session AES-256 key derivation in a single zero-allocation FFM call.
///
/// Writes 32-byte AES key into `out_key32_ptr` and returns `0`, or `ERR_INVALID_ARG (-1)` on invalid
/// scalar/public point.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_crypto_p384_ecdh_sha256(
    priv48_ptr: *const u8,
    priv_len: i32,
    pub_base_ptr: *const u8,
    pub_off: i32,
    pub_len: i32,
    token_base_ptr: *const u8,
    token_off: i32,
    token_len: i32,
    out_key32_ptr: *mut u8,
) -> i32 {
    if priv48_ptr.is_null()
        || pub_base_ptr.is_null()
        || out_key32_ptr.is_null()
        || priv_len != 48
        || pub_off < 0
        || pub_len != 97
        || token_off < 0
        || token_len < 0
        || (token_len > 0 && token_base_ptr.is_null())
    {
        return ERR_INVALID_ARG;
    }
    let Some(pub_end) = (pub_off as usize).checked_add(97) else {
        return ERR_INVALID_ARG;
    };
    let Some(tok_end) = (token_off as usize).checked_add(token_len as usize) else {
        return ERR_INVALID_ARG;
    };
    let out_start = out_key32_ptr as usize;
    let Some(out_end) = out_start.checked_add(32) else {
        return ERR_INVALID_ARG;
    };
    let priv_start = priv48_ptr as usize;
    let Some(priv_end) = priv_start.checked_add(48) else {
        return ERR_INVALID_ARG;
    };
    if priv_start < out_end && out_start < priv_end {
        return ERR_INVALID_ARG;
    }

    let priv_bytes = unsafe { std::slice::from_raw_parts(priv48_ptr, 48) };
    let pub_all = unsafe { std::slice::from_raw_parts(pub_base_ptr, pub_end) };
    let pub_bytes = &pub_all[pub_off as usize..pub_end];
    let tok_bytes: &[u8] = if token_len == 0 {
        &[]
    } else {
        let all = unsafe { std::slice::from_raw_parts(token_base_ptr, tok_end) };
        &all[token_off as usize..tok_end]
    };

    let Ok(sk) = p384::SecretKey::from_slice(priv_bytes) else {
        return ERR_INVALID_ARG;
    };
    let Ok(pk) = p384::PublicKey::from_sec1_bytes(pub_bytes) else {
        return ERR_INVALID_ARG;
    };

    #[cfg(target_arch = "x86_64")]
    {
        if std::arch::is_x86_feature_detected!("avx2")
            && std::arch::is_x86_feature_detected!("bmi2")
            && std::arch::is_x86_feature_detected!("adx")
        {
            unsafe {
                p384_ecdh_sha256_x86_bmi2_adx(&sk, &pk, tok_bytes, out_key32_ptr);
            }
            return 0;
        }
    }

    let shared = p384::ecdh::diffie_hellman(sk.to_nonzero_scalar(), pk.as_affine());
    let mut hasher = Sha256::new();
    hasher.update(tok_bytes);
    hasher.update(shared.raw_secret_bytes().as_slice());
    let digest = hasher.finalize();

    let out_key = unsafe { std::slice::from_raw_parts_mut(out_key32_ptr, 32) };
    out_key.copy_from_slice(digest.as_slice());
    0
}
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi2,adx")]
unsafe fn p384_ecdh_sha256_x86_bmi2_adx(
    sk: &p384::SecretKey,
    pk: &p384::PublicKey,
    tok_bytes: &[u8],
    out_key32_ptr: *mut u8,
) {
    let shared = p384::ecdh::diffie_hellman(sk.to_nonzero_scalar(), pk.as_affine());
    let mut hasher = Sha256::new();
    hasher.update(tok_bytes);
    hasher.update(shared.raw_secret_bytes().as_slice());
    let digest = hasher.finalize();
    let out_key = unsafe { std::slice::from_raw_parts_mut(out_key32_ptr, 32) };
    out_key.copy_from_slice(digest.as_slice());
}

#[inline]
fn update_be_len_prefixed(hasher: &mut Sha256, data: &[u8]) {
    hasher.update((data.len() as i32).to_be_bytes());
    hasher.update(data);
}

#[inline]
fn update_be_image_prefixed(hasher: &mut Sha256, width: i32, height: i32, data: &[u8]) {
    hasher.update(8i32.to_be_bytes());
    hasher.update(width.to_be_bytes());
    hasher.update(height.to_be_bytes());
    hasher.update((data.len() as i32).to_be_bytes());
    hasher.update(data);
}

ffi_export! { -1;
/// Hardware-accelerated (`SHA-NI` / ARMv8 `SHA2`) `Skin.getContentFingerprint()` SHA-256 digest
/// over the 6 length-prefixed render fields (`skinId`, `geometryData`, `skinResourcePatch`,
/// `capeId`, `skinData[w,h,bytes]`, `capeData[w,h,bytes]`) with zero intermediate heap allocations.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_crypto_skin_fingerprint_sha256(
    skin_id_ptr: *const u8,
    skin_id_len: i32,
    geom_ptr: *const u8,
    geom_len: i32,
    patch_ptr: *const u8,
    patch_len: i32,
    cape_id_ptr: *const u8,
    cape_id_len: i32,
    skin_w: i32,
    skin_h: i32,
    skin_ptr: *const u8,
    skin_len: i32,
    cape_w: i32,
    cape_h: i32,
    cape_ptr: *const u8,
    cape_len: i32,
    out_hash32_ptr: *mut u8,
) -> i32 {
    if out_hash32_ptr.is_null()
        || skin_id_len < 0
        || geom_len < 0
        || patch_len < 0
        || cape_id_len < 0
        || skin_len < 0
        || cape_len < 0
        || (skin_id_len > 0 && skin_id_ptr.is_null())
        || (geom_len > 0 && geom_ptr.is_null())
        || (patch_len > 0 && patch_ptr.is_null())
        || (cape_id_len > 0 && cape_id_ptr.is_null())
        || (skin_len > 0 && skin_ptr.is_null())
        || (cape_len > 0 && cape_ptr.is_null())
    {
        return ERR_INVALID_ARG;
    }

    let slice_or_empty = |ptr: *const u8, len: i32| -> &[u8] {
        if len == 0 {
            &[]
        } else {
            unsafe { std::slice::from_raw_parts(ptr, len as usize) }
        }
    };

    let mut hasher = Sha256::new();
    update_be_len_prefixed(&mut hasher, slice_or_empty(skin_id_ptr, skin_id_len));
    update_be_len_prefixed(&mut hasher, slice_or_empty(geom_ptr, geom_len));
    update_be_len_prefixed(&mut hasher, slice_or_empty(patch_ptr, patch_len));
    update_be_len_prefixed(&mut hasher, slice_or_empty(cape_id_ptr, cape_id_len));
    update_be_image_prefixed(&mut hasher, skin_w, skin_h, slice_or_empty(skin_ptr, skin_len));
    update_be_image_prefixed(&mut hasher, cape_w, cape_h, slice_or_empty(cape_ptr, cape_len));

    let digest = hasher.finalize();
    let out = unsafe { std::slice::from_raw_parts_mut(out_hash32_ptr, 32) };
    out.copy_from_slice(digest.as_slice());
    0
}
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2")]
unsafe fn rgba_is_fully_transparent_avx2(rgba: &[u8]) -> bool {
    use std::arch::x86_64::{_mm256_loadu_si256, _mm256_or_si256, _mm256_set1_epi32, _mm256_testz_si256, __m256i};
    let mask = _mm256_set1_epi32(0xFF00_0000u32 as i32);
    let len = rgba.len();
    let ptr = rgba.as_ptr();
    let mut i = 0usize;
    while i + 64 <= len {
        let v0 = unsafe { _mm256_loadu_si256(ptr.add(i) as *const __m256i) };
        let v1 = unsafe { _mm256_loadu_si256(ptr.add(i + 32) as *const __m256i) };
        let combined = _mm256_or_si256(v0, v1);
        if _mm256_testz_si256(combined, mask) == 0 {
            return false;
        }
        i += 64;
    }
    while i + 32 <= len {
        let v = unsafe { _mm256_loadu_si256(ptr.add(i) as *const __m256i) };
        if _mm256_testz_si256(v, mask) == 0 {
            return false;
        }
        i += 32;
    }
    while i + 4 <= len {
        if unsafe { *ptr.add(i + 3) } != 0 {
            return false;
        }
        i += 4;
    }
    true
}

fn rgba_is_fully_transparent_swar(rgba: &[u8]) -> bool {
    const ALPHA_MASK_64: u64 = 0xFF00_0000_FF00_0000u64;
    let len = rgba.len();
    let ptr = rgba.as_ptr();
    let mut i = 0usize;
    while i + 32 <= len {
        let w0 = unsafe { std::ptr::read_unaligned(ptr.add(i) as *const u64) }.to_le();
        let w1 = unsafe { std::ptr::read_unaligned(ptr.add(i + 8) as *const u64) }.to_le();
        let w2 = unsafe { std::ptr::read_unaligned(ptr.add(i + 16) as *const u64) }.to_le();
        let w3 = unsafe { std::ptr::read_unaligned(ptr.add(i + 24) as *const u64) }.to_le();
        if ((w0 | w1 | w2 | w3) & ALPHA_MASK_64) != 0 {
            return false;
        }
        i += 32;
    }
    while i + 4 <= len {
        if unsafe { *ptr.add(i + 3) } != 0 {
            return false;
        }
        i += 4;
    }
    true
}

ffi_export! { -1;
/// SIMD-accelerated RGBA alpha transparency check matching `Skin.isFullyTransparent()`.
///
/// Returns `1` if `rgba_len >= 4`, `rgba_len % 4 == 0`, and every pixel's alpha byte (`rgba[4*k + 3]`)
/// is `0x00`; returns `0` if empty, non-multiple of 4, or any pixel has non-zero alpha; returns
/// `ERR_INVALID_ARG (-1)` on null pointer or negative offset/length.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_rgba_is_fully_transparent(
    rgba_base_ptr: *const u8,
    rgba_off: i32,
    rgba_len: i32,
) -> i32 {
    if rgba_off < 0 || rgba_len < 0 || (rgba_len > 0 && rgba_base_ptr.is_null()) {
        return ERR_INVALID_ARG;
    }
    if rgba_len < 4 || (rgba_len & 3) != 0 {
        return 0;
    }
    let Some(end) = (rgba_off as usize).checked_add(rgba_len as usize) else {
        return ERR_INVALID_ARG;
    };
    let all = unsafe { std::slice::from_raw_parts(rgba_base_ptr, end) };
    let rgba = &all[rgba_off as usize..end];

    #[cfg(target_arch = "x86_64")]
    {
        if std::arch::is_x86_feature_detected!("avx2") {
            return if unsafe { rgba_is_fully_transparent_avx2(rgba) } { 1 } else { 0 };
        }
    }
    if rgba_is_fully_transparent_swar(rgba) { 1 } else { 0 }
}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ctr_and_cfb8_roundtrip_multiple_packets() {
        let key = [0x42u8; 32];
        for use_ctr in [1, 0] {
            let enc = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 1) };
            let dec = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 0) };
            assert!(!enc.is_null() && !dec.is_null());
            for counter in 0..8i64 {
                let msg = format!("Bedrock packet #{counter} with payload data!").repeat(16);
                let mut buf = Vec::with_capacity(msg.len() + 8);
                buf.extend_from_slice(msg.as_bytes());
                buf.extend_from_slice(&[0u8; 8]);
                assert_eq!(
                    unsafe { nukkit_cipher_encrypt_fused(enc, buf.as_mut_ptr(), msg.len() as i32, counter) },
                    0
                );
                assert_ne!(&buf[..msg.len()], msg.as_bytes());
                assert_eq!(
                    unsafe { nukkit_cipher_decrypt_verify_fused(dec, buf.as_mut_ptr(), buf.len() as i32, counter) },
                    0
                );
                assert_eq!(&buf[..msg.len()], msg.as_bytes());
            }
            unsafe {
                nukkit_cipher_destroy(enc);
                nukkit_cipher_destroy(dec);
            }
        }
    }

    #[test]
    fn fused_compress_encrypt_matches_two_step_and_preserves_state_on_insufficient_space() {
        let key = [0x7Au8; 32];
        let hdr = [0x94u8, 0x03u8];
        let payload = b"Bedrock RakNet outbound movement and entity metadata batch payload! ".repeat(12);

        for use_ctr in [1, 0] {
            for &(format, prefix, level) in &[
                (0i32, 0x00i32, 7i32), // 1.20.60+ ZLIB_RAW prefixed
                (0, -1, 7),            // pre-1.20.60 ZLIB_RAW unprefixed
                (0, 0x00, 0),          // < threshold stored block prefixed
                (0, -1, 0),            // < threshold stored block unprefixed
                (1, -1, 6),            // legacy ZLIB unprefixed
            ] {
                let enc_fused = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 1) };
                let enc_ref = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 1) };
                let dec = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 0) };
                assert!(!enc_fused.is_null() && !enc_ref.is_null() && !dec.is_null());

                // Wrong direction check must return ERR_WRONG_DIRECTION (-5) without mutating `dec`.
                let mut tiny = [0u8; 64];
                assert_eq!(
                    unsafe {
                        nukkit_cipher_compress_encrypt(
                            dec,
                            hdr.as_ptr(),
                            hdr.len() as i32,
                            payload.as_ptr(),
                            payload.len() as i32,
                            tiny.as_mut_ptr(),
                            tiny.len() as i32,
                            level,
                            format,
                            prefix,
                            0,
                        )
                    },
                    ERR_WRONG_DIRECTION
                );

                for counter in 0..6i64 {
                    // Midway (counter == 3), force ERR_INSUFFICIENT_SPACE (-2) on `enc_fused`
                    // and verify subsequent packets still encrypt bit-identically to `enc_ref`!
                    if counter == 3 {
                        let mut too_small = [0u8; 14];
                        let rc = unsafe {
                            nukkit_cipher_compress_encrypt(
                                enc_fused,
                                hdr.as_ptr(),
                                hdr.len() as i32,
                                payload.as_ptr(),
                                payload.len() as i32,
                                too_small.as_mut_ptr(),
                                too_small.len() as i32,
                                level,
                                format,
                                prefix,
                                counter,
                            )
                        };
                        assert_eq!(rc, ERR_INSUFFICIENT_SPACE);
                    }

                    let mut fused_wire = vec![0u8; 4096];
                    let fused_len = unsafe {
                        nukkit_cipher_compress_encrypt(
                            enc_fused,
                            hdr.as_ptr(),
                            hdr.len() as i32,
                            payload.as_ptr(),
                            payload.len() as i32,
                            fused_wire.as_mut_ptr(),
                            fused_wire.len() as i32,
                            level,
                            format,
                            prefix,
                            counter,
                        )
                    };
                    assert!(fused_len > 10, "fused_len={fused_len}");
                    fused_wire.truncate(fused_len as usize);
                    assert_eq!(fused_wire[0], 0xFE);

                    // Build reference 2-step frame: 0xFE || [prefix] || compressed || trailer_8
                    let mut ref_wire = Vec::with_capacity(fused_wire.len());
                    ref_wire.push(0xFE);
                    if prefix >= 0 {
                        ref_wire.push(prefix as u8);
                    }
                    if level == 0 {
                        let total_in = hdr.len() + payload.len();
                        let nlen = !total_in;
                        ref_wire.extend_from_slice(&[
                            0x01,
                            (total_in & 0xFF) as u8,
                            ((total_in >> 8) & 0xFF) as u8,
                            (nlen & 0xFF) as u8,
                            ((nlen >> 8) & 0xFF) as u8,
                        ]);
                        ref_wire.extend_from_slice(&hdr);
                        ref_wire.extend_from_slice(&payload);
                    } else {
                        let mut comp = vec![0u8; 4096];
                        let clen = unsafe {
                            crate::zlib::nukkit_zlib_compress_prefixed(
                                hdr.as_ptr(),
                                hdr.len() as i32,
                                payload.as_ptr(),
                                payload.len() as i32,
                                comp.as_mut_ptr(),
                                comp.len() as i32,
                                level,
                                format,
                            )
                        };
                        assert!(clen > 0);
                        ref_wire.extend_from_slice(&comp[..clen as usize]);
                    }
                    let pt_len = ref_wire.len() - 1;
                    ref_wire.extend_from_slice(&[0u8; 8]);
                    assert_eq!(
                        unsafe { nukkit_cipher_encrypt_fused(enc_ref, ref_wire[1..].as_mut_ptr(), pt_len as i32, counter) },
                        0
                    );

                    assert_eq!(
                        fused_wire, ref_wire,
                        "wire mismatch use_ctr={use_ctr} fmt={format} prefix={prefix} lvl={level} counter={counter}"
                    );

                    // Verify decryption and inflate roundtrip
                    let mut dec_copy = fused_wire.clone();
                    assert_eq!(
                        unsafe {
                            nukkit_cipher_decrypt_verify_fused(
                                dec,
                                dec_copy[1..].as_mut_ptr(),
                                (dec_copy.len() - 1) as i32,
                                counter,
                            )
                        },
                        0
                    );
                    let comp_start = if prefix >= 0 { 2 } else { 1 };
                    let comp_end = dec_copy.len() - 8;
                    if prefix >= 0 {
                        assert_eq!(dec_copy[1], prefix as u8);
                    }
                    let mut inflated = vec![0u8; hdr.len() + payload.len()];
                    let dlen = unsafe {
                        crate::zlib::nukkit_zlib_decompress(
                            dec_copy[comp_start..comp_end].as_ptr(),
                            (comp_end - comp_start) as i32,
                            inflated.as_mut_ptr(),
                            inflated.len() as i32,
                            format,
                        )
                    };
                    assert_eq!(dlen as usize, hdr.len() + payload.len());
                    assert_eq!(&inflated[..hdr.len()], &hdr);
                    assert_eq!(&inflated[hdr.len()..], payload.as_slice());
                }

                unsafe {
                    nukkit_cipher_destroy(enc_fused);
                    nukkit_cipher_destroy(enc_ref);
                    nukkit_cipher_destroy(dec);
                }
            }
        }
    }

    #[test]
    fn fused_decrypt_verify_decompress_covers_0x00_0xff_0x01_insufficient_space_and_bad_checksum() {
        let key = [0x5Cu8; 32];
        let hdr = [0x24u8];
        let payload = b"PlayerAuthInputPacket_inbound_raknet_fused_test_payload!".repeat(8);

        for use_ctr in [1, 0] {
            let enc = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 1) };
            let dec = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 0) };
            assert!(!enc.is_null() && !dec.is_null());

            // 1. Wrong direction on encrypt handle returns ERR_WRONG_DIRECTION (-5) without touching state.
            let mut status = [-1i32; 2];
            let mut dummy_wire = [0u8; 32];
            let mut out = vec![0u8; 1024];
            assert_eq!(
                unsafe {
                    nukkit_cipher_decrypt_verify_decompress(
                        enc,
                        dummy_wire.as_mut_ptr(),
                        32,
                        0,
                        1,
                        0,
                        out.as_mut_ptr(),
                        out.len() as i32,
                        status.as_mut_ptr(),
                    )
                },
                ERR_WRONG_DIRECTION
            );

            // 2. Packet #0: prefixed 0x00 (ZLIB_RAW) -> single-call decompressed
            let mut wire0 = vec![0u8; 2048];
            let wlen0 = unsafe {
                nukkit_cipher_compress_encrypt(
                    enc,
                    hdr.as_ptr(),
                    hdr.len() as i32,
                    payload.as_ptr(),
                    payload.len() as i32,
                    wire0.as_mut_ptr(),
                    wire0.len() as i32,
                    7,
                    0,
                    0x00,
                    0,
                )
            };
            assert!(wlen0 > 10);
            wire0.truncate(wlen0 as usize);
            let n0 = unsafe {
                nukkit_cipher_decrypt_verify_decompress(
                    dec,
                    wire0[1..].as_mut_ptr(),
                    (wire0.len() - 1) as i32,
                    0,
                    1,
                    0,
                    out.as_mut_ptr(),
                    out.len() as i32,
                    status.as_mut_ptr(),
                )
            };
            assert_eq!(status, [DEC_STATUS_DECOMPRESSED, 0]);
            assert_eq!(n0 as usize, hdr.len() + payload.len());
            assert_eq!(&out[..hdr.len()], &hdr);
            assert_eq!(&out[hdr.len()..n0 as usize], payload.as_slice());

            // 3. Packet #1: prefixed 0xFF (NONE) -> single-call copied
            let mut wire1 = Vec::with_capacity(1 + 1 + payload.len() + 8);
            wire1.push(0xFE);
            wire1.push(0xFF);
            wire1.extend_from_slice(&payload);
            let pt1 = 1 + payload.len();
            wire1.extend_from_slice(&[0u8; 8]);
            assert_eq!(
                unsafe { nukkit_cipher_encrypt_fused(enc, wire1[1..].as_mut_ptr(), pt1 as i32, 1) },
                0
            );
            let n1 = unsafe {
                nukkit_cipher_decrypt_verify_decompress(
                    dec,
                    wire1[1..].as_mut_ptr(),
                    (wire1.len() - 1) as i32,
                    1,
                    1,
                    0,
                    out.as_mut_ptr(),
                    out.len() as i32,
                    status.as_mut_ptr(),
                )
            };
            assert_eq!(status, [DEC_STATUS_DECOMPRESSED, 0xFF]);
            assert_eq!(n1 as usize, payload.len());
            assert_eq!(&out[..n1 as usize], payload.as_slice());

            // 4. Packet #2: dst_cap too small -> DEC_STATUS_FALLBACK_INPLACE (2), plaintext intact in wire2!
            let mut wire2 = vec![0u8; 2048];
            let wlen2 = unsafe {
                nukkit_cipher_compress_encrypt(
                    enc,
                    hdr.as_ptr(),
                    hdr.len() as i32,
                    payload.as_ptr(),
                    payload.len() as i32,
                    wire2.as_mut_ptr(),
                    wire2.len() as i32,
                    7,
                    0,
                    0x00,
                    2,
                )
            };
            wire2.truncate(wlen2 as usize);
            let n2 = unsafe {
                nukkit_cipher_decrypt_verify_decompress(
                    dec,
                    wire2[1..].as_mut_ptr(),
                    (wire2.len() - 1) as i32,
                    2,
                    1,
                    0,
                    out.as_mut_ptr(),
                    8, // intentionally smaller than decompressed batch
                    status.as_mut_ptr(),
                )
            };
            assert_eq!(n2, 0);
            assert_eq!(status[0], DEC_STATUS_FALLBACK_INPLACE);
            assert_eq!(wire2[1], 0x00);
            // Verify the in-place decrypted compressed payload inflates cleanly on fallback without re-decrypting!
            let d_fb = unsafe {
                crate::zlib::nukkit_zlib_decompress(
                    wire2[2..wire2.len() - 8].as_ptr(),
                    (wire2.len() - 10) as i32,
                    out.as_mut_ptr(),
                    out.len() as i32,
                    0,
                )
            };
            assert_eq!(d_fb as usize, hdr.len() + payload.len());

            // 5. Packet #3: Snappy prefix 0x01 -> DEC_STATUS_FALLBACK_INPLACE (2), cipher stream still synchronized!
            let mut wire3 = vec![0xFE, 0x01, 0xAA, 0xBB, 0xCC];
            wire3.extend_from_slice(&[0u8; 8]);
            assert_eq!(
                unsafe { nukkit_cipher_encrypt_fused(enc, wire3[1..].as_mut_ptr(), 4, 3) },
                0
            );
            let n3 = unsafe {
                nukkit_cipher_decrypt_verify_decompress(
                    dec,
                    wire3[1..].as_mut_ptr(),
                    12,
                    3,
                    1,
                    0,
                    out.as_mut_ptr(),
                    out.len() as i32,
                    status.as_mut_ptr(),
                )
            };
            assert_eq!(n3, 0);
            assert_eq!(status[0], DEC_STATUS_FALLBACK_INPLACE);
            assert_eq!(&wire3[1..5], &[0x01, 0xAA, 0xBB, 0xCC]);

            // 6. Packet #4: corrupted trailer -> DEC_STATUS_BAD_CHECKSUM (1)
            let mut wire4 = vec![0xFE, 0xFF, 0x11, 0x22];
            wire4.extend_from_slice(&[0u8; 8]);
            assert_eq!(
                unsafe { nukkit_cipher_encrypt_fused(enc, wire4[1..].as_mut_ptr(), 3, 4) },
                0
            );
            let last = wire4.len() - 1;
            wire4[last] ^= 0x80;
            let n4 = unsafe {
                nukkit_cipher_decrypt_verify_decompress(
                    dec,
                    wire4[1..].as_mut_ptr(),
                    11,
                    4,
                    1,
                    0,
                    out.as_mut_ptr(),
                    out.len() as i32,
                    status.as_mut_ptr(),
                )
            };
            assert_eq!(n4, 0);
            assert_eq!(status[0], DEC_STATUS_BAD_CHECKSUM);

            unsafe {
                nukkit_cipher_destroy(enc);
                nukkit_cipher_destroy(dec);
            }
        }
    }

    #[test]
    fn fused_snappy_and_none_compress_encrypt_and_decrypt_verify_decompress_roundtrip() {
        let key = [0x3Du8; 32];
        let hdr = [0x6Fu8, 0x02u8];
        let payload = b"Bedrock v1.26.60 Snappy & Uncompressed RakNet batch payload! ".repeat(20);

        for use_ctr in [1, 0] {
            for &(format, prefix, prefixed, default_fmt) in &[
                (3i32, 0x01i32, 1i32, 0i32),    // 1.20.60+ Snappy prefixed (0x01)
                (3, -1, 0, 3),                  // pre-1.20.60 Snappy unprefixed
                (0xFF, 0xFF, 1, 0),             // 1.20.60+ NONE prefixed (0xFF)
                (0xFF, -1, 0, 0xFF),            // unprefixed NONE
            ] {
                let enc = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 1) };
                let dec = unsafe { nukkit_cipher_create(key.as_ptr(), 32, use_ctr, 0) };
                assert!(!enc.is_null() && !dec.is_null());

                for counter in 0..4i64 {
                    let mut wire = vec![0u8; 4096];
                    let wlen = unsafe {
                        nukkit_cipher_compress_encrypt(
                            enc,
                            hdr.as_ptr(),
                            hdr.len() as i32,
                            payload.as_ptr(),
                            payload.len() as i32,
                            wire.as_mut_ptr(),
                            wire.len() as i32,
                            1,
                            format,
                            prefix,
                            counter,
                        )
                    };
                    assert!(wlen > 10);
                    wire.truncate(wlen as usize);
                    assert_eq!(wire[0], 0xFE);

                    let mut out = vec![0u8; hdr.len() + payload.len() + 64];
                    let mut status = [-1i32; 2];
                    let dlen = unsafe {
                        nukkit_cipher_decrypt_verify_decompress(
                            dec,
                            wire[1..].as_mut_ptr(),
                            (wire.len() - 1) as i32,
                            counter,
                            prefixed,
                            default_fmt,
                            out.as_mut_ptr(),
                            out.len() as i32,
                            status.as_mut_ptr(),
                        )
                    };
                    assert_eq!(status, [DEC_STATUS_DECOMPRESSED, format]);
                    assert_eq!(dlen as usize, hdr.len() + payload.len());
                    assert_eq!(&out[..hdr.len()], &hdr);
                    assert_eq!(&out[hdr.len()..dlen as usize], payload.as_slice());
                }

                unsafe {
                    nukkit_cipher_destroy(enc);
                    nukkit_cipher_destroy(dec);
                }
            }
        }
    }

    #[test]
    fn wave18_fused_decrypt_verify_decompress_scan_extracts_varuint_frames() {
        let key = [0x91u8; 32];
        let enc = unsafe { nukkit_cipher_create(key.as_ptr(), 32, 1, 1) };
        let dec = unsafe { nukkit_cipher_create(key.as_ptr(), 32, 1, 0) };
        assert!(!enc.is_null() && !dec.is_null());

        // Build a 2-packet Bedrock batch:
        // Frame 0: len=6, header=0x90 0x01 (PlayerAuthInput = 0x90), body=[1,2,3,4]
        // Frame 1: len=4, header=0x2C (Animate = 0x2C), body=[9,8,7]
        let batch = [
            0x06u8, 0x90, 0x01, 1, 2, 3, 4,
            0x04u8, 0x2C, 9, 8, 7,
        ];
        let mut wire = vec![0u8; 512];
        let wlen = unsafe {
            nukkit_cipher_compress_encrypt(
                enc,
                std::ptr::null(),
                0,
                batch.as_ptr(),
                batch.len() as i32,
                wire.as_mut_ptr(),
                wire.len() as i32,
                7,
                0,
                0x00,
                0,
            )
        };
        assert!(wlen > 10);
        wire.truncate(wlen as usize);

        // Place encrypted wire at non-zero buf_off=5 and output at non-zero dst_off=7 to verify zero-slice base+off!
        let mut padded_wire = vec![0xEEu8; 5 + (wire.len() - 1)];
        padded_wire[5..].copy_from_slice(&wire[1..]);

        let mut dst = vec![0u8; 256];
        let mut quads = [0i32; 16];
        let mut status3 = [-1i32; 3];
        let dlen = unsafe {
            nukkit_cipher_decrypt_verify_decompress_scan(
                dec,
                padded_wire.as_mut_ptr(),
                5,
                (wire.len() - 1) as i32,
                0,
                1,
                0,
                dst.as_mut_ptr(),
                7,
                200,
                4,
                quads.as_mut_ptr(),
                status3.as_mut_ptr(),
            )
        };
        assert_eq!(dlen as usize, batch.len());
        assert_eq!(status3, [DEC_STATUS_DECOMPRESSED, 0, 2]);
        assert_eq!(&dst[7..7 + batch.len()], &batch);
        // Absolute offsets relative to dst base (dst_off = 7):
        // Frame 0: frameStart = 7 + 1 = 8, bodyStart = 7 + 3 = 10, frameEnd = 7 + 7 = 14, pid = 0x90
        assert_eq!(&quads[0..4], &[8, 10, 14, 0x90]);
        // Frame 1: frameStart = 7 + 8 = 15, bodyStart = 7 + 9 = 16, frameEnd = 7 + 12 = 19, pid = 0x2C
        assert_eq!(&quads[4..8], &[15, 16, 19, 0x2C]);

        unsafe {
            nukkit_cipher_destroy(enc);
            nukkit_cipher_destroy(dec);
        }
    }

    #[test]
    fn wave18_p384_es384_sign_verify_high_s_and_ecdh_sha256_roundtrip() {
        use p384::elliptic_curve::ops::Reduce;
        use p384::elliptic_curve::sec1::ToEncodedPoint;

        let sk_a_bytes = [0x13u8; 48];
        let sk_b_bytes = [0x27u8; 48];
        let sk_a = p384::SecretKey::from_slice(&sk_a_bytes).unwrap();
        let sk_b = p384::SecretKey::from_slice(&sk_b_bytes).unwrap();
        let pk_a_sec1 = sk_a.public_key().to_encoded_point(false);
        let pk_b_sec1 = sk_b.public_key().to_encoded_point(false);
        assert_eq!(pk_a_sec1.as_bytes().len(), 97);
        assert_eq!(pk_b_sec1.as_bytes().len(), 97);

        // 1. ES384 sign + verify (including non-zero offsets and high-S signature!)
        let msg = b"xxxx_eyJhbGciOiJFUzM4NCJ9.eyJ4dWlkIjoiMTIzNDU2Nzg5MCJ9_zzzz";
        let mut sig96 = [0u8; 96];
        assert_eq!(
            unsafe {
                nukkit_crypto_es384_sign(
                    msg.as_ptr(),
                    5,
                    (msg.len() - 10) as i32,
                    sk_a_bytes.as_ptr(),
                    48,
                    sig96.as_mut_ptr(),
                )
            },
            0
        );
        assert_eq!(
            unsafe {
                nukkit_crypto_es384_verify(
                    msg.as_ptr(),
                    5,
                    (msg.len() - 10) as i32,
                    sig96.as_ptr(),
                    0,
                    96,
                    pk_a_sec1.as_bytes().as_ptr(),
                    0,
                    97,
                )
            },
            1
        );

        // Construct negated S (`n - s`) to guarantee testing high-S (`s > n/2`) acceptance!
        let parsed_sig = P384Signature::from_slice(&sig96).unwrap();
        let (r_sc, s_sc) = parsed_sig.split_scalars();
        let neg_s: p384::Scalar = -(*s_sc.as_ref());
        let _ = p384::Scalar::reduce_bytes(&[0u8; 48].into());
        let mut high_or_neg_sig = [0u8; 96];
        high_or_neg_sig[..48].copy_from_slice(&r_sc.to_bytes());
        high_or_neg_sig[48..].copy_from_slice(&neg_s.to_bytes());
        assert_ne!(high_or_neg_sig, sig96);
        assert_eq!(
            unsafe {
                nukkit_crypto_es384_verify(
                    msg.as_ptr(),
                    5,
                    (msg.len() - 10) as i32,
                    high_or_neg_sig.as_ptr(),
                    0,
                    96,
                    pk_a_sec1.as_bytes().as_ptr(),
                    0,
                    97,
                )
            },
            1
        );

        // Tampered message & wrong public key must return 0; malformed SEC1 point must return -1.
        assert_eq!(
            unsafe {
                nukkit_crypto_es384_verify(
                    msg.as_ptr(),
                    5,
                    (msg.len() - 10) as i32,
                    sig96.as_ptr(),
                    0,
                    96,
                    pk_b_sec1.as_bytes().as_ptr(),
                    0,
                    97,
                )
            },
            0
        );
        let mut bad_pub = [0u8; 97];
        bad_pub[0] = 0x04;
        assert_eq!(
            unsafe {
                nukkit_crypto_es384_verify(
                    msg.as_ptr(),
                    5,
                    (msg.len() - 10) as i32,
                    sig96.as_ptr(),
                    0,
                    96,
                    bad_pub.as_ptr(),
                    0,
                    97,
                )
            },
            ERR_INVALID_ARG
        );

        // 2. Symmetric ECDH + SHA-256 session key agreement (A -> B == B -> A)
        let token = [0xAAu8; 20];
        let mut key_ab = [0u8; 32];
        let mut key_ba = [0u8; 32];
        assert_eq!(
            unsafe {
                nukkit_crypto_p384_ecdh_sha256(
                    sk_a_bytes.as_ptr(),
                    48,
                    pk_b_sec1.as_bytes().as_ptr(),
                    0,
                    97,
                    token.as_ptr(),
                    4,
                    16,
                    key_ab.as_mut_ptr(),
                )
            },
            0
        );
        assert_eq!(
            unsafe {
                nukkit_crypto_p384_ecdh_sha256(
                    sk_b_bytes.as_ptr(),
                    48,
                    pk_a_sec1.as_bytes().as_ptr(),
                    0,
                    97,
                    token.as_ptr(),
                    4,
                    16,
                    key_ba.as_mut_ptr(),
                )
            },
            0
        );
        assert_eq!(key_ab, key_ba);
        assert_ne!(key_ab, [0u8; 32]);
    }

    #[test]
    fn wave18_skin_fingerprint_sha256_and_rgba_transparency() {
        let mut out_hash = [0u8; 32];
        let skin_id = b"Standard_Custom";
        let geom = b"{\"format_version\":\"1.12.0\"}";
        let patch = b"{\"geometry\":{\"default\":\"geometry.humanoid.custom\"}}";
        let skin_rgba = vec![0u8; 64 * 64 * 4];
        assert_eq!(
            unsafe {
                nukkit_crypto_skin_fingerprint_sha256(
                    skin_id.as_ptr(),
                    skin_id.len() as i32,
                    geom.as_ptr(),
                    geom.len() as i32,
                    patch.as_ptr(),
                    patch.len() as i32,
                    std::ptr::null(),
                    0,
                    64,
                    64,
                    skin_rgba.as_ptr(),
                    skin_rgba.len() as i32,
                    0,
                    0,
                    std::ptr::null(),
                    0,
                    out_hash.as_mut_ptr(),
                )
            },
            0
        );
        // Reference manual SHA-256 matching Java Skin.getContentFingerprint()
        let mut ref_h = Sha256::new();
        for s in [&skin_id[..], &geom[..], &patch[..], &[][..]] {
            ref_h.update((s.len() as i32).to_be_bytes());
            ref_h.update(s);
        }
        for (w, h, d) in [(64i32, 64i32, &skin_rgba[..]), (0i32, 0i32, &[][..])] {
            ref_h.update(8i32.to_be_bytes());
            ref_h.update(w.to_be_bytes());
            ref_h.update(h.to_be_bytes());
            ref_h.update((d.len() as i32).to_be_bytes());
            ref_h.update(d);
        }
        assert_eq!(&out_hash[..], ref_h.finalize().as_slice());

        // RGBA transparency checks: non-zero RGB with 0 alpha is still transparent!
        let mut rgba = vec![0u8; 256 * 256 * 4 + 12];
        for px in rgba[12..].chunks_exact_mut(4) {
            px[0] = 0xFF;
            px[1] = 0x80;
            px[2] = 0x40;
            px[3] = 0x00;
        }
        assert_eq!(
            unsafe { nukkit_rgba_is_fully_transparent(rgba.as_ptr(), 12, (256 * 256 * 4) as i32) },
            1
        );
        // Flip the very last pixel's alpha to 1 -> must return 0!
        let last_alpha = rgba.len() - 1;
        rgba[last_alpha] = 1;
        assert_eq!(
            unsafe { nukkit_rgba_is_fully_transparent(rgba.as_ptr(), 12, (256 * 256 * 4) as i32) },
            0
        );
        // Flip first pixel's alpha to 255 -> must return 0!
        rgba[last_alpha] = 0;
        rgba[12 + 3] = 255;
        assert_eq!(
            unsafe { nukkit_rgba_is_fully_transparent(rgba.as_ptr(), 12, (256 * 256 * 4) as i32) },
            0
        );
        // Malformed lengths (< 4 or % 4 != 0) must return 0
        assert_eq!(unsafe { nukkit_rgba_is_fully_transparent(rgba.as_ptr(), 0, 0) }, 0);
        assert_eq!(unsafe { nukkit_rgba_is_fully_transparent(rgba.as_ptr(), 0, 6) }, 0);
    }
}
