//! High-speed SIMD Deflate / Zlib (`libdeflate`) & pure-Rust `Snappy` (`snap`) compression
//! and decompression with thread-local cached state (zero per-call native malloc).

use libdeflater::{CompressionLvl, Compressor, DecompressionError, Decompressor};
use snap::raw::{Decoder as SnappyDecoder, Encoder as SnappyEncoder};
use std::cell::RefCell;

/// Error status codes returned to Java (all negative; >= 0 is output byte length).
pub const ERR_INVALID_ARG: i32 = -1;
pub const ERR_INSUFFICIENT_SPACE: i32 = -2;
pub const ERR_BAD_DATA: i32 = -3;
pub const ERR_COMPRESS_FAILED: i32 = -4;

/// Compression format selector shared across `zlib` and `crypto`:
/// `0` = raw deflate (RFC 1951), `1` = zlib (RFC 1950), `2` = gzip (RFC 1952), `3` = snappy.
pub const FMT_SNAPPY: i32 = 3;

const MAX_RETAINED_SCRATCH: usize = 256 * 1024;
const MAX_LEVEL: usize = 12;

struct ZlibThreadState {
    compressors: [Option<Compressor>; MAX_LEVEL + 1],
    decompressor: Option<Decompressor>,
    snappy_enc: Option<SnappyEncoder>,
    scratch: Vec<u8>,
    snappy_out: Vec<u8>,
}

impl ZlibThreadState {
    fn new() -> Self {
        Self {
            compressors: std::array::from_fn(|_| None),
            decompressor: None,
            snappy_enc: None,
            scratch: Vec::new(),
            snappy_out: Vec::new(),
        }
    }

    #[inline]
    fn compressor(&mut self, level: i32) -> &mut Compressor {
        let clamped = if level < 0 { 6 } else { level.clamp(0, MAX_LEVEL as i32) as usize };
        self.compressors[clamped].get_or_insert_with(|| {
            let lvl = CompressionLvl::new(clamped as i32).unwrap_or(CompressionLvl::default());
            Compressor::new(lvl)
        })
    }

    #[inline]
    fn decompressor(&mut self) -> &mut Decompressor {
        self.decompressor.get_or_insert_with(Decompressor::new)
    }

    #[inline]
    fn shrink_scratch_if_oversized(&mut self) {
        if self.scratch.capacity() > MAX_RETAINED_SCRATCH {
            self.scratch = Vec::new();
        }
        if self.snappy_out.capacity() > MAX_RETAINED_SCRATCH {
            self.snappy_out = Vec::new();
        }
    }
}

#[inline]
fn snappy_compress_with_state(st: &mut ZlibThreadState, src: &[u8], dst: &mut [u8]) -> Result<usize, i32> {
    let max_len = snap::raw::max_compress_len(src.len());
    if dst.len() >= max_len {
        let enc = st.snappy_enc.get_or_insert_with(SnappyEncoder::new);
        return enc.compress(src, dst).map_err(|_| ERR_COMPRESS_FAILED);
    }
    st.snappy_out.resize(max_len, 0);
    let res = {
        let ZlibThreadState {
            snappy_enc,
            snappy_out,
            ..
        } = st;
        let enc = snappy_enc.get_or_insert_with(SnappyEncoder::new);
        enc.compress(src, snappy_out.as_mut_slice())
    };
    let out = match res {
        Ok(n) if n <= dst.len() => {
            dst[..n].copy_from_slice(&st.snappy_out[..n]);
            Ok(n)
        }
        Ok(_) => Err(ERR_INSUFFICIENT_SPACE),
        Err(_) => Err(ERR_COMPRESS_FAILED),
    };
    st.shrink_scratch_if_oversized();
    out
}

#[inline(always)]
fn snappy_decompress_into(src: &[u8], dst: &mut [u8]) -> Result<usize, i32> {
    match SnappyDecoder::new().decompress(src, dst) {
        Ok(n) => Ok(n),
        Err(snap::Error::BufferTooSmall { .. }) => Err(ERR_INSUFFICIENT_SPACE),
        Err(_) => Err(ERR_BAD_DATA),
    }
}

thread_local! {
    static STATE: RefCell<ZlibThreadState> = RefCell::new(ZlibThreadState::new());
}

#[inline]
fn map_level(level: i32) -> i32 {
    if level < 0 {
        // Java Deflater.DEFAULT_COMPRESSION (-1) -> libdeflate level 6
        6
    } else if level > MAX_LEVEL as i32 {
        MAX_LEVEL as i32
    } else {
        level
    }
}

/// Maximum single-block RFC 1951 stored-block payload length matching zlib's default
/// `pending_buf_size - 5` (`wbits=-15, memLevel=8`).
const MAX_RAW_STORED_BLOCK_LENGTH: usize = 32763;

/// Zero-TLS RFC 1951 §3.2.4 stored-block emitter for `level == 0 && format == 0` (`1..=32763` bytes).
#[inline(always)]
fn try_write_raw_stored_block(hdr: &[u8], body: &[u8], dst: &mut [u8]) -> Option<Result<usize, i32>> {
    let total = hdr.len().checked_add(body.len())?;
    if !(1..=MAX_RAW_STORED_BLOCK_LENGTH).contains(&total) {
        return None;
    }
    let out_len = 5 + total;
    if dst.len() < out_len {
        return Some(Err(ERR_INSUFFICIENT_SPACE));
    }
    let len16 = total as u16;
    let nlen16 = !len16;
    dst[0] = 0x01;
    dst[1..3].copy_from_slice(&len16.to_le_bytes());
    dst[3..5].copy_from_slice(&nlen16.to_le_bytes());
    let hlen = hdr.len();
    if hlen > 0 {
        dst[5..5 + hlen].copy_from_slice(hdr);
    }
    if !body.is_empty() {
        dst[5 + hlen..out_len].copy_from_slice(body);
    }
    Some(Ok(out_len))
}

/// Internal crate helper shared with `crypto::nukkit_cipher_compress_encrypt`.
/// Compresses `hdr || body` into `dst` using the thread-local `libdeflate` / `snap` state.
/// `format`: 0 = raw deflate (RFC 1951), 1 = zlib (RFC 1950), 2 = gzip (RFC 1952), 3 = snappy.
#[inline]
pub(crate) fn compress_slices_into(
    hdr: &[u8],
    body: &[u8],
    dst: &mut [u8],
    level: i32,
    format: i32,
) -> Result<usize, i32> {
    if !matches!(format, 0..=3) {
        return Err(ERR_INVALID_ARG);
    }
    if format == FMT_SNAPPY {
        if hdr.is_empty() {
            return STATE.with(|cell| {
                let mut st = cell.borrow_mut();
                snappy_compress_with_state(&mut st, body, dst)
            });
        }
        let total = hdr.len().checked_add(body.len()).ok_or(ERR_INVALID_ARG)?;
        return STATE.with(|cell| {
            let mut st = cell.borrow_mut();
            st.scratch.clear();
            st.scratch.reserve(total);
            st.scratch.extend_from_slice(hdr);
            st.scratch.extend_from_slice(body);
            let max_len = snap::raw::max_compress_len(total);
            let res = if dst.len() >= max_len {
                let ZlibThreadState {
                    snappy_enc,
                    scratch,
                    ..
                } = &mut *st;
                let enc = snappy_enc.get_or_insert_with(SnappyEncoder::new);
                enc.compress(scratch.as_slice(), dst).map_err(|_| ERR_COMPRESS_FAILED)
            } else {
                st.snappy_out.resize(max_len, 0);
                let r = {
                    let ZlibThreadState {
                        snappy_enc,
                        scratch,
                        snappy_out,
                        ..
                    } = &mut *st;
                    let enc = snappy_enc.get_or_insert_with(SnappyEncoder::new);
                    enc.compress(scratch.as_slice(), snappy_out.as_mut_slice())
                };
                match r {
                    Ok(n) if n <= dst.len() => {
                        dst[..n].copy_from_slice(&st.snappy_out[..n]);
                        Ok(n)
                    }
                    Ok(_) => Err(ERR_INSUFFICIENT_SPACE),
                    Err(_) => Err(ERR_COMPRESS_FAILED),
                }
            };
            st.shrink_scratch_if_oversized();
            res
        });
    }
    if level == 0 && format == 0 {
        if let Some(res) = try_write_raw_stored_block(hdr, body, dst) {
            return res;
        }
    }
    let lvl = map_level(level);
    if hdr.is_empty() {
        return STATE.with(|cell| {
            let mut st = cell.borrow_mut();
            let comp = st.compressor(lvl);
            let res = match format {
                0 => comp.deflate_compress(body, dst),
                1 => comp.zlib_compress(body, dst),
                2 => comp.gzip_compress(body, dst),
                _ => return Err(ERR_INVALID_ARG),
            };
            match res {
                Ok(n) => Ok(n),
                Err(libdeflater::CompressionError::InsufficientSpace) => Err(ERR_INSUFFICIENT_SPACE),
            }
        });
    }
    let total = hdr.len().checked_add(body.len()).ok_or(ERR_INVALID_ARG)?;
    STATE.with(|cell| {
        let mut st = cell.borrow_mut();
        st.scratch.clear();
        st.scratch.reserve(total);
        st.scratch.extend_from_slice(hdr);
        st.scratch.extend_from_slice(body);
        let clamped = lvl.clamp(0, MAX_LEVEL as i32) as usize;
        let ZlibThreadState {
            compressors,
            scratch,
            ..
        } = &mut *st;
        let comp = compressors[clamped].get_or_insert_with(|| {
            let l = CompressionLvl::new(clamped as i32).unwrap_or(CompressionLvl::default());
            Compressor::new(l)
        });
        let res = match format {
            0 => comp.deflate_compress(scratch.as_slice(), dst),
            1 => comp.zlib_compress(scratch.as_slice(), dst),
            2 => comp.gzip_compress(scratch.as_slice(), dst),
            _ => return Err(ERR_INVALID_ARG),
        };
        st.shrink_scratch_if_oversized();
        match res {
            Ok(n) => Ok(n),
            Err(libdeflater::CompressionError::InsufficientSpace) => Err(ERR_INSUFFICIENT_SPACE),
        }
    })
}

ffi_export! { -1;
/// Returns the upper bound on compressed size for `in_len` bytes.
/// `format`: 0 = raw deflate (RFC 1951), 1 = zlib (RFC 1950), 2 = gzip (RFC 1952), 3 = snappy.
#[unsafe(no_mangle)]
pub extern "C" fn nukkit_zlib_compress_bound(in_len: i32, format: i32) -> i32 {
    if in_len < 0 {
        return ERR_INVALID_ARG;
    }
    let n = in_len as usize;
    let bound = match format {
        0 => n.saturating_add((n >> 14).saturating_mul(5)).saturating_add(64),
        1 => n.saturating_add((n >> 14).saturating_mul(5)).saturating_add(80),
        2 => n.saturating_add((n >> 14).saturating_mul(5)).saturating_add(128),
        FMT_SNAPPY => snap::raw::max_compress_len(n),
        _ => return ERR_INVALID_ARG,
    };
    i32::try_from(bound).unwrap_or(i32::MAX)
}
}

ffi_export! { -1;
/// Reads the Snappy uncompressed length varint header from `src[0..src_len]` without decompressing.
/// Returns uncompressed byte length `>= 0`, `ERR_INVALID_ARG` (`-1`), or `ERR_BAD_DATA` (`-3`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_snappy_uncompressed_len(
    src_ptr: *const u8,
    src_len: i32,
) -> i32 {
    if src_len < 0 || (src_len > 0 && src_ptr.is_null()) {
        return ERR_INVALID_ARG;
    }
    if src_len == 0 {
        return ERR_BAD_DATA;
    }
    let src = unsafe { std::slice::from_raw_parts(src_ptr, src_len as usize) };
    match snap::raw::decompress_len(src) {
        Ok(n) => i32::try_from(n).unwrap_or(ERR_BAD_DATA),
        Err(_) => ERR_BAD_DATA,
    }
}
}

/// Upper bound (`16 MiB`) for single-shot RFC 1952 GZIP `ISIZE` pre-allocation.
const GZIP_MAX_SINGLE_MEMBER_OUTPUT: u32 = 16 * 1024 * 1024;

ffi_export! { -1;
/// Inspects a single-member RFC 1952 GZIP slice `src_base[src_off .. src_off + src_len]`
/// without requiring a sliced `MemorySegment` on the Java heap:
/// validates magic/method (`0x1f 0x8b 0x08`) and reserved flags (`(flg & 0xE0) == 0`),
/// skips optional `FEXTRA`/`FNAME`/`FCOMMENT`, verifies optional `FHCRC` (`CRC16`) using
/// hardware SIMD CRC-32 (`libdeflater::Crc`), and returns the trailing 32-bit `ISIZE` (`0..=16 MiB`).
///
/// Returns uncompressed byte length `>= 0`, `ERR_INVALID_ARG` (`-1`),
/// `ERR_INSUFFICIENT_SPACE` (`-2` if `ISIZE > 16 MiB`), or `ERR_BAD_DATA` (`-3`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_gzip_uncompressed_len(
    src_base_ptr: *const u8,
    src_off: i32,
    src_len: i32,
) -> i32 {
    if src_off < 0 || src_len < 0 || (src_len > 0 && src_base_ptr.is_null()) {
        return ERR_INVALID_ARG;
    }
    if src_len < 18 {
        return ERR_BAD_DATA;
    }
    let src = unsafe { std::slice::from_raw_parts(src_base_ptr.add(src_off as usize), src_len as usize) };
    if src[0] != 0x1f || src[1] != 0x8b || src[2] != 0x08 {
        return ERR_BAD_DATA;
    }
    let flg = src[3];
    if (flg & 0xE0) != 0 {
        return ERR_BAD_DATA;
    }
    let body_limit = src.len() - 8;
    let mut pos = 10usize;
    if (flg & 0x04) != 0 {
        if pos + 2 > body_limit {
            return ERR_BAD_DATA;
        }
        let xlen = u16::from_le_bytes([src[pos], src[pos + 1]]) as usize;
        pos += 2;
        if pos + xlen > body_limit {
            return ERR_BAD_DATA;
        }
        pos += xlen;
    }
    if (flg & 0x08) != 0 {
        let Some(rel) = src[pos..body_limit].iter().position(|&b| b == 0) else {
            return ERR_BAD_DATA;
        };
        pos += rel + 1;
    }
    if (flg & 0x10) != 0 {
        let Some(rel) = src[pos..body_limit].iter().position(|&b| b == 0) else {
            return ERR_BAD_DATA;
        };
        pos += rel + 1;
    }
    if (flg & 0x02) != 0 {
        if pos + 2 > body_limit {
            return ERR_BAD_DATA;
        }
        let mut crc = libdeflater::Crc::new();
        crc.update(&src[..pos]);
        let expected_crc16 = u16::from_le_bytes([src[pos], src[pos + 1]]);
        if (crc.sum() as u16) != expected_crc16 {
            return ERR_BAD_DATA;
        }
        pos += 2;
    }
    if pos + 2 > body_limit {
        return ERR_BAD_DATA;
    }
    let isize_u32 = u32::from_le_bytes([
        src[body_limit + 4],
        src[body_limit + 5],
        src[body_limit + 6],
        src[body_limit + 7],
    ]);
    if isize_u32 > GZIP_MAX_SINGLE_MEMBER_OUTPUT {
        return ERR_INSUFFICIENT_SPACE;
    }
    isize_u32 as i32
}
}

ffi_export! { -1;
/// Compresses `src[0..src_len]` into `dst[0..dst_cap]`.
/// `format`: 0 = raw deflate, 1 = zlib, 2 = gzip, 3 = snappy.
/// Returns compressed byte count >= 0, or negative error code (`ERR_INSUFFICIENT_SPACE` = -2).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_zlib_compress(
    src_ptr: *const u8,
    src_len: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
    level: i32,
    format: i32,
) -> i32 {
    if src_len < 0 || dst_cap < 0 || (src_len > 0 && src_ptr.is_null()) || (dst_cap > 0 && dst_ptr.is_null()) {
        return ERR_INVALID_ARG;
    }
    let src = if src_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(src_ptr, src_len as usize) }
    };
    let dst = if dst_cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) }
    };
    if format == FMT_SNAPPY {
        return STATE.with(|cell| {
            let mut st = cell.borrow_mut();
            match snappy_compress_with_state(&mut st, src, dst) {
                Ok(n) => i32::try_from(n).unwrap_or(ERR_COMPRESS_FAILED),
                Err(code) => code,
            }
        });
    }
    if level == 0 && format == 0 {
        if let Some(res) = try_write_raw_stored_block(&[], src, dst) {
            return match res {
                Ok(n) => i32::try_from(n).unwrap_or(ERR_COMPRESS_FAILED),
                Err(code) => code,
            };
        }
    }
    let lvl = map_level(level);
    STATE.with(|cell| {
        let mut st = cell.borrow_mut();
        let comp = st.compressor(lvl);
        let res = match format {
            0 => comp.deflate_compress(src, dst),
            1 => comp.zlib_compress(src, dst),
            2 => comp.gzip_compress(src, dst),
            _ => return ERR_INVALID_ARG,
        };
        match res {
            Ok(n) => i32::try_from(n).unwrap_or(ERR_COMPRESS_FAILED),
            Err(libdeflater::CompressionError::InsufficientSpace) => ERR_INSUFFICIENT_SPACE,
        }
    })
}
}

ffi_export! { -1;
/// Compresses `hdr[0..hdr_len] || body[0..body_len]` into `dst[0..dst_cap]` without requiring
/// Java to allocate a concatenated array. Uses a thread-local native scratch buffer.
/// `format`: 0 = raw deflate, 1 = zlib, 2 = gzip, 3 = snappy.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_zlib_compress_prefixed(
    hdr_ptr: *const u8,
    hdr_len: i32,
    body_ptr: *const u8,
    body_len: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
    level: i32,
    format: i32,
) -> i32 {
    if hdr_len < 0
        || body_len < 0
        || dst_cap < 0
        || (hdr_len > 0 && hdr_ptr.is_null())
        || (body_len > 0 && body_ptr.is_null())
        || (dst_cap > 0 && dst_ptr.is_null())
    {
        return ERR_INVALID_ARG;
    }
    if hdr_len == 0 {
        return unsafe { nukkit_zlib_compress(body_ptr, body_len, dst_ptr, dst_cap, level, format) };
    }
    let total = match (hdr_len as usize).checked_add(body_len as usize) {
        Some(v) => v,
        None => return ERR_INVALID_ARG,
    };
    let hdr = unsafe { std::slice::from_raw_parts(hdr_ptr, hdr_len as usize) };
    let body = if body_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(body_ptr, body_len as usize) }
    };
    let dst = if dst_cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) }
    };
    if format == FMT_SNAPPY {
        return match compress_slices_into(hdr, body, dst, level, FMT_SNAPPY) {
            Ok(n) => i32::try_from(n).unwrap_or(ERR_COMPRESS_FAILED),
            Err(code) => code,
        };
    }
    if level == 0 && format == 0 {
        if let Some(res) = try_write_raw_stored_block(hdr, body, dst) {
            return match res {
                Ok(n) => i32::try_from(n).unwrap_or(ERR_COMPRESS_FAILED),
                Err(code) => code,
            };
        }
    }
    let lvl = map_level(level);
    STATE.with(|cell| {
        let mut st = cell.borrow_mut();
        st.scratch.clear();
        st.scratch.reserve(total);
        st.scratch.extend_from_slice(hdr);
        st.scratch.extend_from_slice(body);
        let clamped = lvl.clamp(0, MAX_LEVEL as i32) as usize;
        let ZlibThreadState {
            compressors,
            scratch,
            ..
        } = &mut *st;
        let comp = compressors[clamped].get_or_insert_with(|| {
            let l = CompressionLvl::new(clamped as i32).unwrap_or(CompressionLvl::default());
            Compressor::new(l)
        });
        let res = match format {
            0 => comp.deflate_compress(scratch.as_slice(), dst),
            1 => comp.zlib_compress(scratch.as_slice(), dst),
            2 => comp.gzip_compress(scratch.as_slice(), dst),
            _ => return ERR_INVALID_ARG,
        };
        st.shrink_scratch_if_oversized();
        match res {
            Ok(n) => i32::try_from(n).unwrap_or(ERR_COMPRESS_FAILED),
            Err(libdeflater::CompressionError::InsufficientSpace) => ERR_INSUFFICIENT_SPACE,
        }
    })
}
}

#[inline(always)]
fn gzip_decompress_single_member(dec: &mut Decompressor, src: &[u8], dst: &mut [u8]) -> Result<usize, i32> {
    if src.len() < 18 {
        return Err(ERR_BAD_DATA);
    }
    match dec.gzip_decompress(src, dst) {
        Ok(out_written) => {
            let n = src.len();
            let trailer8 = &src[n - 8..n];
            let tail_crc = u32::from_le_bytes([trailer8[0], trailer8[1], trailer8[2], trailer8[3]]);
            let tail_isize = u32::from_le_bytes([trailer8[4], trailer8[5], trailer8[6], trailer8[7]]);
            if tail_isize != (out_written as u32) || libdeflater::crc32(&dst[..out_written]) != tail_crc {
                // Multi-member GZIP or trailing bytes after member 1: signal streaming fallback.
                return Err(ERR_INSUFFICIENT_SPACE);
            }
            if n >= 36 {
                let mut i = 18usize;
                let end = n - 10;
                while i <= end {
                    if src[i] == 0x1f
                        && src[i + 1] == 0x8b
                        && src[i + 2] == 0x08
                        && &src[i - 8..i] == trailer8
                    {
                        return Err(ERR_INSUFFICIENT_SPACE);
                    }
                    i += 1;
                }
            }
            Ok(out_written)
        }
        Err(DecompressionError::InsufficientSpace) => Err(ERR_INSUFFICIENT_SPACE),
        Err(DecompressionError::BadData) => Err(ERR_BAD_DATA),
    }
}

/// Internal crate helper shared with `crypto::nukkit_cipher_decrypt_verify_decompress`.
/// Decompresses `src` into `dst` using the thread-local `libdeflate` state or pure-Rust `snap`
/// without panicking even on re-entrant borrow (`panic = "abort"` safe).
/// `format`: 0 = raw deflate (RFC 1951), 1 = zlib (RFC 1950), 2 = gzip (RFC 1952), 3 = snappy.
#[inline(always)]
pub(crate) fn decompress_slice_into(src: &[u8], dst: &mut [u8], format: i32) -> Result<usize, i32> {
    if format == FMT_SNAPPY {
        return snappy_decompress_into(src, dst);
    }
    STATE
        .try_with(|cell| {
            let Ok(mut st) = cell.try_borrow_mut() else {
                return Err(ERR_INSUFFICIENT_SPACE);
            };
            let dec = st.decompressor();
            if format == 2 {
                return gzip_decompress_single_member(dec, src, dst);
            }
            let res = match format {
                0 => dec.deflate_decompress(src, dst),
                1 => dec.zlib_decompress(src, dst),
                _ => return Err(ERR_INVALID_ARG),
            };
            match res {
                Ok(n) => Ok(n),
                Err(DecompressionError::InsufficientSpace) => Err(ERR_INSUFFICIENT_SPACE),
                Err(DecompressionError::BadData) => Err(ERR_BAD_DATA),
            }
        })
        .unwrap_or(Err(ERR_INSUFFICIENT_SPACE))
}

ffi_export! { -1;
/// Decompresses `src[0..src_len]` into `dst[0..dst_cap]`.
/// `format`: 0 = raw deflate, 1 = zlib, 2 = gzip, 3 = snappy.
/// Returns decompressed byte count >= 0, or `ERR_INSUFFICIENT_SPACE` (-2) if `dst_cap` was too small,
/// or `ERR_BAD_DATA` (-3) on corrupt/truncated stream.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_zlib_decompress(
    src_ptr: *const u8,
    src_len: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
    format: i32,
) -> i32 {
    if src_len < 0 || dst_cap < 0 || (src_len > 0 && src_ptr.is_null()) || (dst_cap > 0 && dst_ptr.is_null()) {
        return ERR_INVALID_ARG;
    }
    let src = if src_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(src_ptr, src_len as usize) }
    };
    let dst = if dst_cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) }
    };
    if format == FMT_SNAPPY {
        return match snappy_decompress_into(src, dst) {
            Ok(n) => i32::try_from(n).unwrap_or(ERR_BAD_DATA),
            Err(code) => code,
        };
    }
    STATE.with(|cell| {
        let mut st = cell.borrow_mut();
        let dec = st.decompressor();
        if format == 2 {
            return match gzip_decompress_single_member(dec, src, dst) {
                Ok(n) => i32::try_from(n).unwrap_or(ERR_BAD_DATA),
                Err(code) => code,
            };
        }
        let res = match format {
            0 => dec.deflate_decompress(src, dst),
            1 => dec.zlib_decompress(src, dst),
            _ => return ERR_INVALID_ARG,
        };
        match res {
            Ok(n) => i32::try_from(n).unwrap_or(ERR_BAD_DATA),
            Err(DecompressionError::InsufficientSpace) => ERR_INSUFFICIENT_SPACE,
            Err(DecompressionError::BadData) => ERR_BAD_DATA,
        }
    })
}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_raw_and_zlib_and_prefixed() {
        let payload = b"Nukkit-MOT Bedrock packet payload repeated repeated repeated 1234567890!".repeat(64);
        let mut comp = vec![0u8; nukkit_zlib_compress_bound(payload.len() as i32, 0) as usize];
        let mut out = vec![0u8; payload.len()];
        for fmt in [0, 1, 2] {
            for lvl in [0, 1, 5, 7, 9] {
                let c_len = unsafe {
                    nukkit_zlib_compress(
                        payload.as_ptr(),
                        payload.len() as i32,
                        comp.as_mut_ptr(),
                        comp.len() as i32,
                        lvl,
                        fmt,
                    )
                };
                assert!(c_len > 0, "fmt={fmt} lvl={lvl} c_len={c_len}");
                let d_len = unsafe {
                    nukkit_zlib_decompress(
                        comp.as_ptr(),
                        c_len,
                        out.as_mut_ptr(),
                        out.len() as i32,
                        fmt,
                    )
                };
                assert_eq!(d_len as usize, payload.len());
                assert_eq!(&out[..d_len as usize], payload.as_slice());
            }
        }
        // Prefixed
        let hdr = [0x82u8, 0x05u8];
        let c_len = unsafe {
            nukkit_zlib_compress_prefixed(
                hdr.as_ptr(),
                hdr.len() as i32,
                payload.as_ptr(),
                payload.len() as i32,
                comp.as_mut_ptr(),
                comp.len() as i32,
                7,
                0,
            )
        };
        assert!(c_len > 0);
        let mut out2 = vec![0u8; hdr.len() + payload.len()];
        let d_len = unsafe {
            nukkit_zlib_decompress(comp.as_ptr(), c_len, out2.as_mut_ptr(), out2.len() as i32, 0)
        };
        assert_eq!(d_len as usize, hdr.len() + payload.len());
        assert_eq!(&out2[..2], &hdr);
        assert_eq!(&out2[2..], payload.as_slice());

        // Exact RFC 1951 stored-block framing for level == 0 && format == 0 (1..=32763 bytes)
        let raw_len = unsafe {
            nukkit_zlib_compress_prefixed(
                hdr.as_ptr(),
                hdr.len() as i32,
                payload.as_ptr(),
                payload.len() as i32,
                comp.as_mut_ptr(),
                comp.len() as i32,
                0,
                0,
            )
        };
        let total = hdr.len() + payload.len();
        assert_eq!(raw_len as usize, 5 + total);
        assert_eq!(comp[0], 0x01);
        assert_eq!(u16::from_le_bytes([comp[1], comp[2]]), total as u16);
        assert_eq!(u16::from_le_bytes([comp[3], comp[4]]), !(total as u16));
    }

    #[test]
    fn roundtrip_snappy_empty_prefixed_tight_buffer_and_errors() {
        // 1. Empty payload roundtrip
        let mut empty_comp = [0u8; 32];
        let ec_len = unsafe {
            nukkit_zlib_compress(std::ptr::null(), 0, empty_comp.as_mut_ptr(), 32, 1, FMT_SNAPPY)
        };
        assert_eq!(ec_len, 1);
        assert_eq!(empty_comp[0], 0x00);
        assert_eq!(unsafe { nukkit_snappy_uncompressed_len(empty_comp.as_ptr(), ec_len) }, 0);
        let ed_len = unsafe {
            nukkit_zlib_decompress(empty_comp.as_ptr(), ec_len, std::ptr::null_mut(), 0, FMT_SNAPPY)
        };
        assert_eq!(ed_len, 0);

        // 2. Direct & tight-buffer roundtrip + prefixed roundtrip
        let payload = b"Bedrock SubChunk Snappy payload 0123456789ABCDEF ".repeat(80);
        let bound = nukkit_zlib_compress_bound(payload.len() as i32, FMT_SNAPPY);
        assert!(bound > payload.len() as i32);
        let mut comp = vec![0u8; bound as usize];
        let c_len = unsafe {
            nukkit_zlib_compress(
                payload.as_ptr(),
                payload.len() as i32,
                comp.as_mut_ptr(),
                comp.len() as i32,
                1,
                FMT_SNAPPY,
            )
        };
        assert!(c_len > 0 && (c_len as usize) < payload.len());
        assert_eq!(
            unsafe { nukkit_snappy_uncompressed_len(comp.as_ptr(), c_len) },
            payload.len() as i32
        );

        // Tight output buffer (exact compressed size < max_compress_len) must still succeed via TLS scratch
        let mut tight = vec![0u8; c_len as usize];
        let tight_len = unsafe {
            nukkit_zlib_compress(
                payload.as_ptr(),
                payload.len() as i32,
                tight.as_mut_ptr(),
                tight.len() as i32,
                1,
                FMT_SNAPPY,
            )
        };
        assert_eq!(tight_len, c_len);
        assert_eq!(tight, &comp[..c_len as usize]);

        // 1 byte smaller than actual compressed output -> ERR_INSUFFICIENT_SPACE (-2)
        let too_small_c = unsafe {
            nukkit_zlib_compress(
                payload.as_ptr(),
                payload.len() as i32,
                tight.as_mut_ptr(),
                c_len - 1,
                1,
                FMT_SNAPPY,
            )
        };
        assert_eq!(too_small_c, ERR_INSUFFICIENT_SPACE);

        let mut out = vec![0u8; payload.len()];
        let d_len = unsafe {
            nukkit_zlib_decompress(
                comp.as_ptr(),
                c_len,
                out.as_mut_ptr(),
                out.len() as i32,
                FMT_SNAPPY,
            )
        };
        assert_eq!(d_len as usize, payload.len());
        assert_eq!(out, payload);

        // Decompress insufficient space (-2) and corrupt stream (-3)
        assert_eq!(
            unsafe {
                nukkit_zlib_decompress(
                    comp.as_ptr(),
                    c_len,
                    out.as_mut_ptr(),
                    (payload.len() - 1) as i32,
                    FMT_SNAPPY,
                )
            },
            ERR_INSUFFICIENT_SPACE
        );
        let oversized_hdr = [0xFFu8, 0x10, 0x20, 0x30];
        assert_eq!(
            unsafe { nukkit_zlib_decompress(oversized_hdr.as_ptr(), 4, out.as_mut_ptr(), 1024, FMT_SNAPPY) },
            ERR_INSUFFICIENT_SPACE
        );
        let corrupt = [0x08u8, 0xFF, 0xFF, 0xFF];
        assert_eq!(
            unsafe { nukkit_zlib_decompress(corrupt.as_ptr(), 4, out.as_mut_ptr(), 1024, FMT_SNAPPY) },
            ERR_BAD_DATA
        );

        // Prefixed Snappy roundtrip
        let hdr = [0x94u8, 0x05u8];
        let pc_len = unsafe {
            nukkit_zlib_compress_prefixed(
                hdr.as_ptr(),
                hdr.len() as i32,
                payload.as_ptr(),
                payload.len() as i32,
                comp.as_mut_ptr(),
                comp.len() as i32,
                1,
                FMT_SNAPPY,
            )
        };
        assert!(pc_len > 0);
        let mut pout = vec![0u8; hdr.len() + payload.len()];
        let pd_len = unsafe {
            nukkit_zlib_decompress(comp.as_ptr(), pc_len, pout.as_mut_ptr(), pout.len() as i32, FMT_SNAPPY)
        };
        assert_eq!(pd_len as usize, hdr.len() + payload.len());
        assert_eq!(&pout[..2], &hdr);
        assert_eq!(&pout[2..], payload.as_slice());
    }

    #[test]
    fn gzip_uncompressed_len_handles_flags_fhcrc_multimember_and_errors() {
        let payload = b"Nukkit NBTIO GZIP player profile payload 0123456789".repeat(120);
        let bound = nukkit_zlib_compress_bound(payload.len() as i32, 2) as usize;
        let mut gz = vec![0u8; bound];
        let gz_len = unsafe {
            nukkit_zlib_compress(
                payload.as_ptr(),
                payload.len() as i32,
                gz.as_mut_ptr(),
                gz.len() as i32,
                1,
                2,
            )
        };
        assert!(gz_len > 18);
        gz.truncate(gz_len as usize);

        assert_eq!(
            unsafe { nukkit_gzip_uncompressed_len(gz.as_ptr(), 0, gz.len() as i32) },
            payload.len() as i32
        );
        // Non-zero offset test (zero-slice FFM base + offset)
        let mut padded_gz = vec![0xAAu8; 7];
        padded_gz.extend_from_slice(&gz);
        assert_eq!(
            unsafe { nukkit_gzip_uncompressed_len(padded_gz.as_ptr(), 7, gz.len() as i32) },
            payload.len() as i32
        );
        let mut out = vec![0u8; payload.len()];
        assert_eq!(
            unsafe {
                nukkit_zlib_decompress(
                    gz.as_ptr(),
                    gz.len() as i32,
                    out.as_mut_ptr(),
                    out.len() as i32,
                    2,
                )
            },
            payload.len() as i32
        );
        assert_eq!(out, payload);

        // Multi-member GZIP must be rejected by single-shot decompress so Java falls back to streaming MemberInputStream
        let mut multi = gz.clone();
        multi.extend_from_slice(&gz);
        let multi_hint = unsafe { nukkit_gzip_uncompressed_len(multi.as_ptr(), 0, multi.len() as i32) };
        assert_eq!(multi_hint, payload.len() as i32);
        let mut multi_out = vec![0u8; multi_hint as usize];
        assert!(
            unsafe {
                nukkit_zlib_decompress(
                    multi.as_ptr(),
                    multi.len() as i32,
                    multi_out.as_mut_ptr(),
                    multi_out.len() as i32,
                    2,
                )
            } < 0
        );

        // Build RFC 1952 header with FTEXT | FHCRC | FEXTRA | FNAME | FCOMMENT
        let raw_deflate_and_trailer = &gz[10..];
        let mut rich_hdr = vec![
            0x1f,
            0x8b,
            0x08,
            0x01 | 0x02 | 0x04 | 0x08 | 0x10,
            0,
            0,
            0,
            0,
            0,
            3,
        ];
        rich_hdr.extend_from_slice(&3u16.to_le_bytes());
        rich_hdr.extend_from_slice(&[0xAA, 0xBB, 0xCC]);
        rich_hdr.extend_from_slice(b"player.dat\0");
        rich_hdr.extend_from_slice(b"save comment\0");
        let mut crc = libdeflater::Crc::new();
        crc.update(&rich_hdr);
        let hcrc16 = crc.sum() as u16;
        rich_hdr.extend_from_slice(&hcrc16.to_le_bytes());
        let hcrc_pos = rich_hdr.len() - 2;
        rich_hdr.extend_from_slice(raw_deflate_and_trailer);

        assert_eq!(
            unsafe { nukkit_gzip_uncompressed_len(rich_hdr.as_ptr(), 0, rich_hdr.len() as i32) },
            payload.len() as i32
        );
        // Corrupt FHCRC must be rejected with ERR_BAD_DATA (-3)
        let mut bad_hcrc = rich_hdr.clone();
        bad_hcrc[hcrc_pos] ^= 0xFF;
        assert_eq!(
            unsafe { nukkit_gzip_uncompressed_len(bad_hcrc.as_ptr(), 0, bad_hcrc.len() as i32) },
            ERR_BAD_DATA
        );
        assert_eq!(unsafe { nukkit_gzip_uncompressed_len(gz.as_ptr(), 0, 10) }, ERR_BAD_DATA);
    }
}
