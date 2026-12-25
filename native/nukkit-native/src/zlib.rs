//! High-speed SIMD Deflate / Zlib compression & decompression backed by `libdeflate`
//! with thread-local cached compressor/decompressor state (zero per-call native malloc).

use libdeflater::{CompressionLvl, Compressor, DecompressionError, Decompressor};
use std::cell::RefCell;

/// Error status codes returned to Java (all negative; >= 0 is output byte length).
pub const ERR_INVALID_ARG: i32 = -1;
pub const ERR_INSUFFICIENT_SPACE: i32 = -2;
pub const ERR_BAD_DATA: i32 = -3;
pub const ERR_COMPRESS_FAILED: i32 = -4;

const MAX_RETAINED_SCRATCH: usize = 256 * 1024;
const MAX_LEVEL: usize = 12;

struct ZlibThreadState {
    compressors: [Option<Compressor>; MAX_LEVEL + 1],
    decompressor: Option<Decompressor>,
    scratch: Vec<u8>,
}

impl ZlibThreadState {
    fn new() -> Self {
        Self {
            compressors: std::array::from_fn(|_| None),
            decompressor: None,
            scratch: Vec::new(),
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
/// Compresses `hdr || body` into `dst` using the thread-local `libdeflate` state.
/// `format`: 0 = raw deflate (RFC 1951), 1 = zlib (RFC 1950), 2 = gzip (RFC 1952).
#[inline]
pub(crate) fn compress_slices_into(
    hdr: &[u8],
    body: &[u8],
    dst: &mut [u8],
    level: i32,
    format: i32,
) -> Result<usize, i32> {
    if !matches!(format, 0..=2) {
        return Err(ERR_INVALID_ARG);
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

/// Returns the upper bound on compressed size for `in_len` bytes.
/// `format`: 0 = raw deflate (RFC 1951), 1 = zlib (RFC 1950), 2 = gzip (RFC 1952).
#[unsafe(no_mangle)]
pub extern "C" fn nukkit_zlib_compress_bound(in_len: i32, format: i32) -> i32 {
    if in_len < 0 {
        return ERR_INVALID_ARG;
    }
    let n = in_len as usize;
    // Upper bound matching libdeflate guarantees plus safe headroom (works for all levels 0..12).
    // libdeflate worst-case stored block overhead is 5 bytes per 65535 bytes + 18 byte header/trailer.
    let bound = match format {
        0 => n.saturating_add((n >> 14).saturating_mul(5)).saturating_add(64),
        1 => n.saturating_add((n >> 14).saturating_mul(5)).saturating_add(80),
        2 => n.saturating_add((n >> 14).saturating_mul(5)).saturating_add(128),
        _ => return ERR_INVALID_ARG,
    };
    i32::try_from(bound).unwrap_or(i32::MAX)
}

/// Compresses `src[0..src_len]` into `dst[0..dst_cap]`.
/// `format`: 0 = raw deflate, 1 = zlib, 2 = gzip.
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

/// Compresses `hdr[0..hdr_len] || body[0..body_len]` into `dst[0..dst_cap]` without requiring
/// Java to allocate a concatenated array. Uses a thread-local native scratch buffer.
/// `format`: 0 = raw deflate, 1 = zlib, 2 = gzip.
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
        // Split borrow: borrow compressors and scratch separately.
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

/// Internal crate helper shared with `crypto::nukkit_cipher_decrypt_verify_decompress`.
/// Decompresses `src` into `dst` using the thread-local `libdeflate` state without panicking
/// even on re-entrant borrow (`panic = "abort"` safe).
/// `format`: 0 = raw deflate (RFC 1951), 1 = zlib (RFC 1950), 2 = gzip (RFC 1952).
#[inline(always)]
pub(crate) fn decompress_slice_into(src: &[u8], dst: &mut [u8], format: i32) -> Result<usize, i32> {
    STATE
        .try_with(|cell| {
            let Ok(mut st) = cell.try_borrow_mut() else {
                return Err(ERR_INSUFFICIENT_SPACE);
            };
            let dec = st.decompressor();
            let res = match format {
                0 => dec.deflate_decompress(src, dst),
                1 => dec.zlib_decompress(src, dst),
                2 => dec.gzip_decompress(src, dst),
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

/// Decompresses `src[0..src_len]` into `dst[0..dst_cap]`.
/// `format`: 0 = raw deflate, 1 = zlib, 2 = gzip.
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
    STATE.with(|cell| {
        let mut st = cell.borrow_mut();
        let dec = st.decompressor();
        let res = match format {
            0 => dec.deflate_decompress(src, dst),
            1 => dec.zlib_decompress(src, dst),
            2 => dec.gzip_decompress(src, dst),
            _ => return ERR_INVALID_ARG,
        };
        match res {
            Ok(n) => i32::try_from(n).unwrap_or(ERR_BAD_DATA),
            Err(DecompressionError::InsufficientSpace) => ERR_INSUFFICIENT_SPACE,
            Err(DecompressionError::BadData) => ERR_BAD_DATA,
        }
    })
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
}
