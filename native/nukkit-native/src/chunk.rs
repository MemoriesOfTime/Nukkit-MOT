//! High-speed subchunk network palette repacking, LevelDB word unpacking, and cuboid
//! block-state pair extraction for `StateBlockStorage`.

use std::cell::RefCell;

const SECTION_SIZE: usize = 4096;
const LINEAR_PALETTE_LIMIT: usize = 16;

// Bedrock BitArrayVersion widths >= V2 (wire minimum for network subchunks is V2 = 2 bits/block)
#[inline]
fn repack_4bit_lut_simd(src_words: &[u32], lut: &[u8; 16], pal_len: u8, dst: &mut [u8]) -> bool {
    debug_assert_eq!(src_words.len(), 512);
    debug_assert_eq!(dst.len(), 2048);

    #[cfg(target_arch = "x86_64")]
    {
        if std::arch::is_x86_feature_detected!("avx2") {
            return unsafe { repack_4bit_lut_avx2(src_words.as_ptr() as *const u8, lut, pal_len, dst.as_mut_ptr()) };
        }
    }
    #[cfg(target_arch = "aarch64")]
    {
        return unsafe { repack_4bit_lut_neon(src_words.as_ptr() as *const u8, lut, pal_len, dst.as_mut_ptr()) };
    }
    #[allow(unreachable_code)]
    repack_4bit_lut_scalar(src_words, lut, pal_len, dst)
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2")]
unsafe fn repack_4bit_lut_avx2(src: *const u8, lut: &[u8; 16], pal_len: u8, dst: *mut u8) -> bool {
    use std::arch::x86_64::*;
    unsafe {
        let lut128 = _mm_loadu_si128(lut.as_ptr() as *const __m128i);
        let lut256 = _mm256_broadcastsi128_si256(lut128);
        let mask_lo = _mm256_set1_epi8(0x0F);
        let mut vmax = _mm256_setzero_si256();

        let mut off = 0usize;
        while off < 2048 {
            let v = _mm256_loadu_si256(src.add(off) as *const __m256i);
            let lo = _mm256_and_si256(v, mask_lo);
            let hi = _mm256_and_si256(_mm256_srli_epi16(v, 4), mask_lo);
            vmax = _mm256_max_epu8(vmax, _mm256_max_epu8(lo, hi));
            let mlo = _mm256_shuffle_epi8(lut256, lo);
            let mhi = _mm256_slli_epi16(_mm256_shuffle_epi8(lut256, hi), 4);
            let out_v = _mm256_or_si256(mlo, mhi);
            _mm256_storeu_si256(dst.add(off) as *mut __m256i, out_v);
            off += 32;
        }
        if pal_len < 16 {
            let mut tmp = [0u8; 32];
            _mm256_storeu_si256(tmp.as_mut_ptr() as *mut __m256i, vmax);
            for b in tmp {
                if b >= pal_len {
                    return false;
                }
            }
        }
        true
    }
}

#[cfg(target_arch = "aarch64")]
unsafe fn repack_4bit_lut_neon(src: *const u8, lut: &[u8; 16], pal_len: u8, dst: *mut u8) -> bool {
    use std::arch::aarch64::*;
    unsafe {
        let lut_v = vld1q_u8(lut.as_ptr());
        let mask_lo = vdupq_n_u8(0x0F);
        let mut vmax = vdupq_n_u8(0);
        let mut off = 0usize;
        while off < 2048 {
            let v = vld1q_u8(src.add(off));
            let lo = vandq_u8(v, mask_lo);
            let hi = vshrq_n_u8(v, 4);
            vmax = vmaxq_u8(vmax, vmaxq_u8(lo, hi));
            let mlo = vqtbl1q_u8(lut_v, lo);
            let mhi = vshlq_n_u8(vqtbl1q_u8(lut_v, hi), 4);
            vst1q_u8(dst.add(off), vorrq_u8(mlo, mhi));
            off += 16;
        }
        if pal_len < 16 && vmaxvq_u8(vmax) >= pal_len {
            return false;
        }
        true
    }
}

#[allow(dead_code)]
fn repack_4bit_lut_scalar(src_words: &[u32], lut: &[u8; 16], pal_len: u8, dst: &mut [u8]) -> bool {
    let mut bad = 0u32;
    let mut pos = 0usize;
    let plen = pal_len as usize;
    for &sw in src_words {
        let mut w = sw;
        let mut ow = 0u32;
        for s in 0..8u32 {
            let nib = (w & 0xF) as usize;
            bad |= (nib >= plen) as u32;
            w >>= 4;
            ow |= (lut[nib] as u32) << (s * 4);
        }
        dst[pos..pos + 4].copy_from_slice(&ow.to_le_bytes());
        pos += 4;
    }
    bad == 0
}

#[inline]
fn repack_2bit_lut_simd(src_words: &[u32], lut: &[u8; 4], pal_len: u8, dst: &mut [u8]) -> bool {
    debug_assert_eq!(src_words.len(), 256);
    debug_assert_eq!(dst.len(), 1024);
    let mut nib_lut = [0u8; 16];
    let mut bad_lut = [0u8; 16];
    for nib in 0..16usize {
        let c0 = nib & 3;
        let c1 = nib >> 2;
        nib_lut[nib] = lut[c0] | (lut[c1] << 2);
        bad_lut[nib] = ((c0 >= pal_len as usize) || (c1 >= pal_len as usize)) as u8;
    }

    #[cfg(target_arch = "x86_64")]
    {
        if std::arch::is_x86_feature_detected!("avx2") {
            return unsafe {
                repack_2bit_lut_avx2(
                    src_words.as_ptr() as *const u8,
                    &nib_lut,
                    &bad_lut,
                    pal_len,
                    dst.as_mut_ptr(),
                )
            };
        }
    }
    #[cfg(target_arch = "aarch64")]
    {
        return unsafe {
            repack_2bit_lut_neon(
                src_words.as_ptr() as *const u8,
                &nib_lut,
                &bad_lut,
                pal_len,
                dst.as_mut_ptr(),
            )
        };
    }
    #[allow(unreachable_code)]
    repack_2bit_lut_scalar(src_words, &nib_lut, &bad_lut, pal_len, dst)
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2")]
unsafe fn repack_2bit_lut_avx2(
    src: *const u8,
    nib_lut: &[u8; 16],
    bad_lut: &[u8; 16],
    pal_len: u8,
    dst: *mut u8,
) -> bool {
    use std::arch::x86_64::*;
    unsafe {
        let lut256 = _mm256_broadcastsi128_si256(_mm_loadu_si128(nib_lut.as_ptr() as *const __m128i));
        let bad256 = _mm256_broadcastsi128_si256(_mm_loadu_si128(bad_lut.as_ptr() as *const __m128i));
        let mask_lo = _mm256_set1_epi8(0x0F);
        let mut vbad = _mm256_setzero_si256();
        let mut off = 0usize;
        while off < 1024 {
            let v = _mm256_loadu_si256(src.add(off) as *const __m256i);
            let lo = _mm256_and_si256(v, mask_lo);
            let hi = _mm256_and_si256(_mm256_srli_epi16(v, 4), mask_lo);
            if pal_len < 4 {
                vbad = _mm256_or_si256(
                    vbad,
                    _mm256_or_si256(_mm256_shuffle_epi8(bad256, lo), _mm256_shuffle_epi8(bad256, hi)),
                );
            }
            let mlo = _mm256_shuffle_epi8(lut256, lo);
            let mhi = _mm256_slli_epi16(_mm256_shuffle_epi8(lut256, hi), 4);
            _mm256_storeu_si256(dst.add(off) as *mut __m256i, _mm256_or_si256(mlo, mhi));
            off += 32;
        }
        pal_len >= 4 || _mm256_testz_si256(vbad, vbad) != 0
    }
}

#[cfg(target_arch = "aarch64")]
unsafe fn repack_2bit_lut_neon(
    src: *const u8,
    nib_lut: &[u8; 16],
    bad_lut: &[u8; 16],
    pal_len: u8,
    dst: *mut u8,
) -> bool {
    use std::arch::aarch64::*;
    unsafe {
        let lut_v = vld1q_u8(nib_lut.as_ptr());
        let bad_v = vld1q_u8(bad_lut.as_ptr());
        let mask_lo = vdupq_n_u8(0x0F);
        let mut vbad = vdupq_n_u8(0);
        let mut off = 0usize;
        while off < 1024 {
            let v = vld1q_u8(src.add(off));
            let lo = vandq_u8(v, mask_lo);
            let hi = vshrq_n_u8(v, 4);
            if pal_len < 4 {
                vbad = vorrq_u8(vbad, vorrq_u8(vqtbl1q_u8(bad_v, lo), vqtbl1q_u8(bad_v, hi)));
            }
            let mlo = vqtbl1q_u8(lut_v, lo);
            let mhi = vshlq_n_u8(vqtbl1q_u8(lut_v, hi), 4);
            vst1q_u8(dst.add(off), vorrq_u8(mlo, mhi));
            off += 16;
        }
        pal_len >= 4 || vmaxvq_u8(vbad) == 0
    }
}

#[allow(dead_code)]
fn repack_2bit_lut_scalar(
    src_words: &[u32],
    nib_lut: &[u8; 16],
    bad_lut: &[u8; 16],
    pal_len: u8,
    dst: &mut [u8],
) -> bool {
    let mut bad = 0u8;
    let src_bytes = unsafe { std::slice::from_raw_parts(src_words.as_ptr() as *const u8, 1024) };
    for i in 0..1024 {
        let b = src_bytes[i];
        let lo = (b & 0x0F) as usize;
        let hi = (b >> 4) as usize;
        if pal_len < 4 {
            bad |= bad_lut[lo] | bad_lut[hi];
        }
        dst[i] = nib_lut[lo] | (nib_lut[hi] << 4);
    }
    bad == 0
}

#[inline]
fn repack_1to2_simd(src_words: &[u32], m0: u8, m1: u8, check_pal1: bool, dst: &mut [u8]) -> bool {
    debug_assert_eq!(src_words.len(), 128);
    debug_assert_eq!(dst.len(), 1024);
    if check_pal1 {
        let mut any_nonzero = 0u32;
        for &sw in src_words {
            any_nonzero |= sw;
        }
        if any_nonzero != 0 {
            return false;
        }
    }

    #[cfg(target_arch = "x86_64")]
    {
        if std::arch::is_x86_feature_detected!("bmi2") {
            unsafe { repack_1to2_bmi2(src_words, m0 as u64, m1 as u64, dst.as_mut_ptr()) };
            return true;
        }
    }
    repack_1to2_lut_scalar(src_words, m0, m1, dst);
    true
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "bmi2")]
unsafe fn repack_1to2_bmi2(src_words: &[u32], m0: u64, m1: u64, dst: *mut u8) {
    use std::arch::x86_64::_pdep_u64;
    const MASK: u64 = 0x5555_5555_5555_5555;
    let base = MASK.wrapping_mul(m0);
    let diff = m0 ^ m1;
    for (i, &sw) in src_words.iter().enumerate() {
        let spread = _pdep_u64(sw as u64, MASK);
        let out64 = base ^ spread.wrapping_mul(diff);
        unsafe {
            std::ptr::copy_nonoverlapping(out64.to_le_bytes().as_ptr(), dst.add(i * 8), 8);
        }
    }
}

fn repack_1to2_lut_scalar(src_words: &[u32], m0: u8, m1: u8, dst: &mut [u8]) {
    let mut nib_lut = [0u8; 16];
    for nib in 0..16usize {
        let c0 = if (nib & 1) == 0 { m0 } else { m1 };
        let c1 = if (nib & 2) == 0 { m0 } else { m1 };
        let c2 = if (nib & 4) == 0 { m0 } else { m1 };
        let c3 = if (nib & 8) == 0 { m0 } else { m1 };
        nib_lut[nib] = c0 | (c1 << 2) | (c2 << 4) | (c3 << 6);
    }
    let mut out_pos = 0usize;
    for &sw in src_words {
        let b = sw.to_le_bytes();
        dst[out_pos] = nib_lut[(b[0] & 0x0F) as usize];
        dst[out_pos + 1] = nib_lut[(b[0] >> 4) as usize];
        dst[out_pos + 2] = nib_lut[(b[1] & 0x0F) as usize];
        dst[out_pos + 3] = nib_lut[(b[1] >> 4) as usize];
        dst[out_pos + 4] = nib_lut[(b[2] & 0x0F) as usize];
        dst[out_pos + 5] = nib_lut[(b[2] >> 4) as usize];
        dst[out_pos + 6] = nib_lut[(b[3] & 0x0F) as usize];
        dst[out_pos + 7] = nib_lut[(b[3] >> 4) as usize];
        out_pos += 8;
    }
}

#[inline]
fn repack_4to2_lut_simd(src_words: &[u32], lut: &[u8; 16], pal_len: u8, dst: &mut [u8]) -> bool {
    debug_assert_eq!(src_words.len(), 512);
    debug_assert_eq!(dst.len(), 1024);

    #[cfg(target_arch = "x86_64")]
    {
        if std::arch::is_x86_feature_detected!("avx2") {
            return unsafe { repack_4to2_lut_avx2(src_words.as_ptr() as *const u8, lut, pal_len, dst.as_mut_ptr()) };
        }
    }
    #[cfg(target_arch = "aarch64")]
    {
        return unsafe { repack_4to2_lut_neon(src_words.as_ptr() as *const u8, lut, pal_len, dst.as_mut_ptr()) };
    }
    #[allow(unreachable_code)]
    repack_4to2_lut_scalar(src_words, lut, pal_len, dst)
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2")]
unsafe fn repack_4to2_lut_avx2(src: *const u8, lut: &[u8; 16], pal_len: u8, dst: *mut u8) -> bool {
    use std::arch::x86_64::*;
    unsafe {
        let lut256 = _mm256_broadcastsi128_si256(_mm_loadu_si128(lut.as_ptr() as *const __m128i));
        let mask_lo = _mm256_set1_epi8(0x0F);
        let weights = _mm256_set1_epi16(0x1001);
        let zero = _mm256_setzero_si256();
        let mut vmax = zero;

        let mut off = 0usize;
        while off < 2048 {
            let v = _mm256_loadu_si256(src.add(off) as *const __m256i);
            let lo = _mm256_and_si256(v, mask_lo);
            let hi = _mm256_and_si256(_mm256_srli_epi16(v, 4), mask_lo);
            if pal_len < 16 {
                vmax = _mm256_max_epu8(vmax, _mm256_max_epu8(lo, hi));
            }
            let mlo = _mm256_shuffle_epi8(lut256, lo);
            let mhi = _mm256_slli_epi16(_mm256_shuffle_epi8(lut256, hi), 2);
            let p = _mm256_or_si256(mlo, mhi);
            let pairs16 = _mm256_maddubs_epi16(p, weights);
            let packed = _mm256_packus_epi16(pairs16, zero);
            let ordered = _mm256_permute4x64_epi64(packed, 0xD8);
            _mm_storeu_si128(dst.add(off >> 1) as *mut __m128i, _mm256_castsi256_si128(ordered));
            off += 32;
        }
        if pal_len < 16 {
            let mut tmp = [0u8; 32];
            _mm256_storeu_si256(tmp.as_mut_ptr() as *mut __m256i, vmax);
            for b in tmp {
                if b >= pal_len {
                    return false;
                }
            }
        }
        true
    }
}

#[cfg(target_arch = "aarch64")]
unsafe fn repack_4to2_lut_neon(src: *const u8, lut: &[u8; 16], pal_len: u8, dst: *mut u8) -> bool {
    use std::arch::aarch64::*;
    unsafe {
        let lut_v = vld1q_u8(lut.as_ptr());
        let mask_lo = vdupq_n_u8(0x0F);
        let mut vmax = vdupq_n_u8(0);
        let mut off = 0usize;
        while off < 2048 {
            let v0 = vld1q_u8(src.add(off));
            let v1 = vld1q_u8(src.add(off + 16));
            let lo0 = vandq_u8(v0, mask_lo);
            let hi0 = vshrq_n_u8(v0, 4);
            let lo1 = vandq_u8(v1, mask_lo);
            let hi1 = vshrq_n_u8(v1, 4);
            if pal_len < 16 {
                vmax = vmaxq_u8(vmax, vmaxq_u8(vmaxq_u8(lo0, hi0), vmaxq_u8(lo1, hi1)));
            }
            let p0 = vorrq_u8(vqtbl1q_u8(lut_v, lo0), vshlq_n_u8(vqtbl1q_u8(lut_v, hi0), 2));
            let p1 = vorrq_u8(vqtbl1q_u8(lut_v, lo1), vshlq_n_u8(vqtbl1q_u8(lut_v, hi1), 2));
            let even = vuzp1q_u8(p0, p1);
            let odd = vuzp2q_u8(p0, p1);
            vst1q_u8(dst.add(off >> 1), vorrq_u8(even, vshlq_n_u8(odd, 4)));
            off += 32;
        }
        if pal_len < 16 && vmaxvq_u8(vmax) >= pal_len {
            return false;
        }
        true
    }
}

#[allow(dead_code)]
fn repack_4to2_lut_scalar(src_words: &[u32], lut: &[u8; 16], pal_len: u8, dst: &mut [u8]) -> bool {
    let plen = pal_len as usize;
    let mut bad = 0u32;
    for i in 0..256usize {
        let w0 = src_words[i * 2];
        let w1 = src_words[i * 2 + 1];
        let mut ow = 0u32;
        for s in 0..8u32 {
            let c0 = ((w0 >> (s * 4)) & 0xF) as usize;
            let c1 = ((w1 >> (s * 4)) & 0xF) as usize;
            if plen < 16 {
                bad |= ((c0 >= plen) | (c1 >= plen)) as u32;
            }
            ow |= (lut[c0] as u32) << (s * 2);
            ow |= (lut[c1] as u32) << (16 + s * 2);
        }
        dst[i * 4..i * 4 + 4].copy_from_slice(&ow.to_le_bytes());
    }
    bad == 0
}

#[inline]
fn repack_3bit_pair_lut(src_words: &[u32], net_index: &[i32], pal_len: usize, check_bounds: bool, dst: &mut [u8]) -> bool {
    debug_assert_eq!(src_words.len(), 410);
    debug_assert_eq!(dst.len(), 1640);
    let mut pair_lut = [0u8; 64];
    let mut bad_lut = [0u8; 64];
    for idx6 in 0..64usize {
        let c0 = idx6 & 7;
        let c1 = idx6 >> 3;
        let m0 = if c0 < pal_len { net_index[c0].max(0) as u8 } else { 0 };
        let m1 = if c1 < pal_len { net_index[c1].max(0) as u8 } else { 0 };
        pair_lut[idx6] = m0 | (m1 << 3);
        bad_lut[idx6] = ((c0 >= pal_len) || (c1 >= pal_len)) as u8;
    }

    let mut bad = 0u8;
    for (wi, &sw) in src_words[..409].iter().enumerate() {
        let p0 = (sw & 0x3F) as usize;
        let p1 = ((sw >> 6) & 0x3F) as usize;
        let p2 = ((sw >> 12) & 0x3F) as usize;
        let p3 = ((sw >> 18) & 0x3F) as usize;
        let p4 = ((sw >> 24) & 0x3F) as usize;
        if check_bounds {
            bad |= bad_lut[p0] | bad_lut[p1] | bad_lut[p2] | bad_lut[p3] | bad_lut[p4];
        }
        let ow = (pair_lut[p0] as u32)
            | ((pair_lut[p1] as u32) << 6)
            | ((pair_lut[p2] as u32) << 12)
            | ((pair_lut[p3] as u32) << 18)
            | ((pair_lut[p4] as u32) << 24);
        let pos = wi * 4;
        dst[pos..pos + 4].copy_from_slice(&ow.to_le_bytes());
    }
    // Tail word 409: 6 valid cells (3 pairs, bits 0..17); input padding bits 18..31 ignored, output bits 18..31 zeroed.
    let sw_tail = src_words[409];
    let p0 = (sw_tail & 0x3F) as usize;
    let p1 = ((sw_tail >> 6) & 0x3F) as usize;
    let p2 = ((sw_tail >> 12) & 0x3F) as usize;
    if check_bounds {
        bad |= bad_lut[p0] | bad_lut[p1] | bad_lut[p2];
    }
    if bad != 0 {
        return false;
    }
    let ow_tail = (pair_lut[p0] as u32)
        | ((pair_lut[p1] as u32) << 6)
        | ((pair_lut[p2] as u32) << 12);
    dst[409 * 4..410 * 4].copy_from_slice(&ow_tail.to_le_bytes());
    true
}

#[inline]
fn repack_5bit_unrolled(src_words: &[u32], net_index: &[i32], pal_len: usize, check_bounds: bool, dst: &mut [u8]) -> bool {
    debug_assert_eq!(src_words.len(), 683);
    debug_assert_eq!(dst.len(), 2732);
    let mut lut = [0u8; 32];
    for k in 0..pal_len {
        lut[k] = net_index[k].max(0) as u8;
    }
    let mut bad = 0u32;
    for (wi, &sw) in src_words[..682].iter().enumerate() {
        let c0 = (sw & 0x1F) as usize;
        let c1 = ((sw >> 5) & 0x1F) as usize;
        let c2 = ((sw >> 10) & 0x1F) as usize;
        let c3 = ((sw >> 15) & 0x1F) as usize;
        let c4 = ((sw >> 20) & 0x1F) as usize;
        let c5 = ((sw >> 25) & 0x1F) as usize;
        if check_bounds {
            bad |= ((c0 >= pal_len)
                | (c1 >= pal_len)
                | (c2 >= pal_len)
                | (c3 >= pal_len)
                | (c4 >= pal_len)
                | (c5 >= pal_len)) as u32;
        }
        let ow = (lut[c0] as u32)
            | ((lut[c1] as u32) << 5)
            | ((lut[c2] as u32) << 10)
            | ((lut[c3] as u32) << 15)
            | ((lut[c4] as u32) << 20)
            | ((lut[c5] as u32) << 25);
        let pos = wi * 4;
        dst[pos..pos + 4].copy_from_slice(&ow.to_le_bytes());
    }
    // Tail word 682: 4 valid cells (bits 0..19); input padding bits 20..31 ignored, output bits 20..31 zeroed.
    let sw_tail = src_words[682];
    let c0 = (sw_tail & 0x1F) as usize;
    let c1 = ((sw_tail >> 5) & 0x1F) as usize;
    let c2 = ((sw_tail >> 10) & 0x1F) as usize;
    let c3 = ((sw_tail >> 15) & 0x1F) as usize;
    if check_bounds {
        bad |= ((c0 >= pal_len) | (c1 >= pal_len) | (c2 >= pal_len) | (c3 >= pal_len)) as u32;
    }
    if bad != 0 {
        return false;
    }
    let ow_tail = (lut[c0] as u32)
        | ((lut[c1] as u32) << 5)
        | ((lut[c2] as u32) << 10)
        | ((lut[c3] as u32) << 15);
    dst[682 * 4..683 * 4].copy_from_slice(&ow_tail.to_le_bytes());
    true
}

#[inline]
fn repack_6bit_unrolled(src_words: &[u32], net_index: &[i32], pal_len: usize, check_bounds: bool, dst: &mut [u8]) -> bool {
    debug_assert_eq!(src_words.len(), 820);
    debug_assert_eq!(dst.len(), 3280);
    let mut lut = [0u8; 64];
    for k in 0..pal_len {
        lut[k] = net_index[k].max(0) as u8;
    }
    let mut bad = 0u32;
    for (wi, &sw) in src_words[..819].iter().enumerate() {
        let c0 = (sw & 0x3F) as usize;
        let c1 = ((sw >> 6) & 0x3F) as usize;
        let c2 = ((sw >> 12) & 0x3F) as usize;
        let c3 = ((sw >> 18) & 0x3F) as usize;
        let c4 = ((sw >> 24) & 0x3F) as usize;
        if check_bounds {
            bad |= ((c0 >= pal_len)
                | (c1 >= pal_len)
                | (c2 >= pal_len)
                | (c3 >= pal_len)
                | (c4 >= pal_len)) as u32;
        }
        let ow = (lut[c0] as u32)
            | ((lut[c1] as u32) << 6)
            | ((lut[c2] as u32) << 12)
            | ((lut[c3] as u32) << 18)
            | ((lut[c4] as u32) << 24);
        let pos = wi * 4;
        dst[pos..pos + 4].copy_from_slice(&ow.to_le_bytes());
    }
    // Tail word 819: 1 valid cell (bits 0..5); input padding bits 6..31 ignored, output bits 6..31 zeroed.
    let c0 = (src_words[819] & 0x3F) as usize;
    if check_bounds && c0 >= pal_len {
        return false;
    }
    if bad != 0 {
        return false;
    }
    let ow_tail = lut[c0] as u32;
    dst[819 * 4..820 * 4].copy_from_slice(&ow_tail.to_le_bytes());
    true
}

#[inline]
fn repack_8bit_lut(src_words: &[u32], net_index: &[i32], pal_len: usize, check_bounds: bool, dst: &mut [u8]) -> bool {
    debug_assert_eq!(src_words.len(), 1024);
    debug_assert_eq!(dst.len(), 4096);
    let mut lut = [0u8; 256];
    for k in 0..pal_len {
        lut[k] = net_index[k].max(0) as u8;
    }
    #[cfg(target_endian = "little")]
    {
        let src = unsafe { std::slice::from_raw_parts(src_words.as_ptr() as *const u8, 4096) };
        if !check_bounds {
            let mut off = 0usize;
            while off < 4096 {
                dst[off] = lut[src[off] as usize];
                dst[off + 1] = lut[src[off + 1] as usize];
                dst[off + 2] = lut[src[off + 2] as usize];
                dst[off + 3] = lut[src[off + 3] as usize];
                dst[off + 4] = lut[src[off + 4] as usize];
                dst[off + 5] = lut[src[off + 5] as usize];
                dst[off + 6] = lut[src[off + 6] as usize];
                dst[off + 7] = lut[src[off + 7] as usize];
                off += 8;
            }
            return true;
        }
        let mut max_b = 0u8;
        let mut off = 0usize;
        while off < 4096 {
            let b0 = src[off];
            let b1 = src[off + 1];
            let b2 = src[off + 2];
            let b3 = src[off + 3];
            let b4 = src[off + 4];
            let b5 = src[off + 5];
            let b6 = src[off + 6];
            let b7 = src[off + 7];
            max_b = max_b.max(b0).max(b1).max(b2).max(b3).max(b4).max(b5).max(b6).max(b7);
            dst[off] = lut[b0 as usize];
            dst[off + 1] = lut[b1 as usize];
            dst[off + 2] = lut[b2 as usize];
            dst[off + 3] = lut[b3 as usize];
            dst[off + 4] = lut[b4 as usize];
            dst[off + 5] = lut[b5 as usize];
            dst[off + 6] = lut[b6 as usize];
            dst[off + 7] = lut[b7 as usize];
            off += 8;
        }
        (max_b as usize) < pal_len
    }
    #[cfg(target_endian = "big")]
    {
        let mut max_b = 0usize;
        for (wi, &sw) in src_words.iter().enumerate() {
            let b0 = (sw & 0xFF) as usize;
            let b1 = ((sw >> 8) & 0xFF) as usize;
            let b2 = ((sw >> 16) & 0xFF) as usize;
            let b3 = ((sw >> 24) & 0xFF) as usize;
            if check_bounds {
                max_b = max_b.max(b0).max(b1).max(b2).max(b3);
            }
            let ow = (lut[b0] as u32)
                | ((lut[b1] as u32) << 8)
                | ((lut[b2] as u32) << 16)
                | ((lut[b3] as u32) << 24);
            dst[wi * 4..wi * 4 + 4].copy_from_slice(&ow.to_le_bytes());
        }
        !check_bounds || max_b < pal_len
    }
}

#[inline]
fn select_network_version(palette_size: usize) -> (u8, usize, usize) {
    // Returns (bits_per_block, entries_per_word, word_count)
    let max_idx = palette_size.saturating_sub(1);
    if max_idx <= 3 {
        (2, 16, 256)
    } else if max_idx <= 7 {
        (3, 10, 410)
    } else if max_idx <= 15 {
        (4, 8, 512)
    } else if max_idx <= 31 {
        (5, 6, 683)
    } else if max_idx <= 63 {
        (6, 5, 820)
    } else if max_idx <= 255 {
        (8, 4, 1024)
    } else {
        (16, 2, 2048)
    }
}

#[inline]
fn put_zigzag_varint(dst: &mut [u8], pos: &mut usize, value: i32) -> bool {
    let mut v = ((value << 1) ^ (value >> 31)) as u32;
    let mut p = *pos;
    let cap = dst.len();
    loop {
        if p >= cap {
            return false;
        }
        if (v & !0x7Fu32) == 0 {
            dst[p] = v as u8;
            *pos = p + 1;
            return true;
        }
        dst[p] = ((v & 0x7F) | 0x80) as u8;
        p += 1;
        v >>= 7;
    }
}

struct ChunkScratch {
    net_index: Vec<i32>,
    net_palette: Vec<i32>,
    canon_slot: Vec<i32>,
    // Open-addressed hash table for palette_size > 16: (key = net_id, val = net_slot + 1; 0 = empty)
    ht_keys: Vec<i32>,
    ht_vals: Vec<u32>,
}

impl ChunkScratch {
    fn new() -> Self {
        Self {
            net_index: Vec::with_capacity(256),
            net_palette: Vec::with_capacity(256),
            canon_slot: Vec::with_capacity(256),
            ht_keys: Vec::new(),
            ht_vals: Vec::new(),
        }
    }

    #[inline]
    fn reset(&mut self, palette_size: usize) {
        self.net_index.clear();
        self.net_index.resize(palette_size, -1);
        self.net_palette.clear();
        self.net_palette.reserve(palette_size + 1);
    }

    #[inline]
    fn reset_compact(&mut self, palette_size: usize) {
        self.net_index.clear();
        self.net_index.resize(palette_size, -1);
        self.canon_slot.clear();
        self.canon_slot.resize(palette_size, -1);
    }

    fn init_ht(&mut self, expected: usize) {
        let cap = (expected * 2).next_power_of_two().max(64);
        self.ht_keys.clear();
        self.ht_keys.resize(cap, 0);
        self.ht_vals.clear();
        self.ht_vals.resize(cap, 0);
        let mask = cap - 1;
        for (slot, &id) in self.net_palette.iter().enumerate() {
            let mut h = mix32(id as u32) & mask;
            while self.ht_vals[h] != 0 {
                h = (h + 1) & mask;
            }
            self.ht_keys[h] = id;
            self.ht_vals[h] = (slot + 1) as u32;
        }
    }

    #[inline]
    fn ht_get_or_insert(&mut self, id: i32) -> usize {
        let mask = self.ht_vals.len() - 1;
        let mut h = mix32(id as u32) & mask;
        loop {
            let v = self.ht_vals[h];
            if v == 0 {
                let slot = self.net_palette.len();
                self.net_palette.push(id);
                self.ht_keys[h] = id;
                self.ht_vals[h] = (slot + 1) as u32;
                return slot;
            }
            if self.ht_keys[h] == id {
                return (v - 1) as usize;
            }
            h = (h + 1) & mask;
        }
    }
}

#[inline(always)]
fn mix32(mut x: u32) -> usize {
    x ^= x >> 16;
    x = x.wrapping_mul(0x7feb_352d);
    x ^= x >> 15;
    x = x.wrapping_mul(0x846c_a68b);
    x ^= x >> 16;
    x as usize
}

thread_local! {
    static CHUNK_SCRATCH: RefCell<ChunkScratch> = RefCell::new(ChunkScratch::new());
}

ffi_export! { -1;
/// Single-pass Rust implementation of `StateBlockStorage.writeSizedNetworkPalette` when
/// `bitArray` is `Pow2BitArray` or `PaddedBitArray` of 4096 entries and all `palette_len`
/// local states already have their resolved `local_net_ids[local]` runtime/hash IDs.
///
/// Exact parity with Java:
/// - Air (`air_net_id`) is always network palette slot 0.
/// - First-use discovery order across cells `0..4096` with exact alias merging.
/// - Minimum wire bit width `V2..V16`.
/// - Writes `[header_byte][out_words LE][zigzag varint paletteSize][zigzag varint netIds...]`.
///
/// Return values:
/// - `>= 0`: bytes written to `out_ptr`
/// - `-1`: invalid argument / null pointer
/// - `-2`: `out_cap` too small
/// - `-3`: corrupt cell index (`local >= palette_len`) -> caller falls back to Java `get(cell)` exception
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_network_section(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    local_net_ids_ptr: *const i32,
    palette_len: i32,
    air_net_id: i32,
    out_ptr: *mut u8,
    out_cap: i32,
) -> i32 {
    if src_words_ptr.is_null()
        || local_net_ids_ptr.is_null()
        || out_ptr.is_null()
        || src_words_len <= 0
        || palette_len <= 0
        || out_cap <= 0
        || src_bits <= 0
        || src_bits > 16
    {
        return -1;
    }
    let src_bits_u = src_bits as u32;
    let src_entries = (32 / src_bits_u) as usize;
    let src_mask = ((1u64 << src_bits_u) - 1) as u32;
    let needed_words = SECTION_SIZE.div_ceil(src_entries);
    if (src_words_len as usize) < needed_words {
        return -1;
    }

    let src_words = unsafe { std::slice::from_raw_parts(src_words_ptr, needed_words) };
    let local_net_ids = unsafe { std::slice::from_raw_parts(local_net_ids_ptr, palette_len as usize) };
    let out = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_cap as usize) };
    let pal_len = palette_len as usize;

    CHUNK_SCRATCH.with(|cell| {
        let mut sc = cell.borrow_mut();
        sc.reset(pal_len);
        sc.net_palette.push(air_net_id);
        let mut use_ht = false;
        let mut remaining = pal_len;

        // Pass 1: discover used palette slots in exact cell order 0..4096.
        // Identical consecutive full words cannot introduce unseen palette entries or new corrupt
        // cell indices once a full word has completed without early break.
        let mut cell_idx = 0usize;
        let mut prev_full_word: Option<u32> = None;
        'discover: for &sw in src_words {
            let limit = SECTION_SIZE.min(cell_idx + src_entries);
            let is_full_word = limit - cell_idx == src_entries;
            if is_full_word && prev_full_word == Some(sw) {
                cell_idx = limit;
                continue;
            }
            let mut word = sw;
            while cell_idx < limit {
                let local = (word & src_mask) as usize;
                word >>= src_bits_u;
                if local >= pal_len {
                    return -3;
                }
                if sc.net_index[local] < 0 {
                    let net_id = local_net_ids[local];
                    let slot = if use_ht {
                        sc.ht_get_or_insert(net_id)
                    } else {
                        let mut found = None;
                        for (p, &existing) in sc.net_palette.iter().enumerate() {
                            if existing == net_id {
                                found = Some(p);
                                break;
                            }
                        }
                        match found {
                            Some(p) => p,
                            None => {
                                let p = sc.net_palette.len();
                                sc.net_palette.push(net_id);
                                if sc.net_palette.len() > LINEAR_PALETTE_LIMIT {
                                    sc.init_ht(pal_len + 1);
                                    use_ht = true;
                                }
                                p
                            }
                        }
                    };
                    sc.net_index[local] = slot as i32;
                    remaining -= 1;
                    if remaining == 0 {
                        break 'discover;
                    }
                }
                cell_idx += 1;
            }
            if is_full_word {
                prev_full_word = Some(sw);
            }
        }
        // If Pass 1 scanned all 4096 cells without early `remaining == 0` exit, or `pal_len >= 2^src_bits`,
        // every cell in `src_words` is already proven `< pal_len`.
        let bounds_proven = remaining > 0 || (src_bits_u < 32 && pal_len >= (1usize << src_bits_u));

        let net_pal_size = sc.net_palette.len();
        let (dst_bits, dst_entries, out_word_count) = select_network_version(net_pal_size);
        let word_bytes = out_word_count * 4;
        let worst_needed = 1 + word_bytes + (net_pal_size + 1) * 5;
        if out.len() < worst_needed {
            return -2;
        }

        // Write runtime palette header byte: (bits << 1) | 1
        out[0] = (dst_bits << 1) | 1;
        let mut pos = 1usize;

        // Pass 2: repack 4096 cells into LE u32 words
        let net_index = sc.net_index.as_slice();
        let dst_bits_u = dst_bits as u32;
        let check_bounds = !bounds_proven;

        if !repack_mapped_cells_le(
            src_words,
            src_bits_u,
            src_entries,
            src_mask,
            net_index,
            pal_len,
            dst_bits_u,
            dst_entries,
            out_word_count,
            check_bounds,
            &mut out[pos..pos + word_bytes],
        ) {
            return -3;
        }
        pos += word_bytes;

        // Write ZigZag VarInt palette count + entries
        if !put_zigzag_varint(out, &mut pos, net_pal_size as i32) {
            return -2;
        }
        for &net_id in &sc.net_palette {
            if !put_zigzag_varint(out, &mut pos, net_id) {
                return -2;
            }
        }
        pos as i32
    })
}
}

ffi_export! { -1;
/// Bulk little-endian `u32` unpack from raw byte slice into Java `int[]` (zero per-word ByteBuf bounds checks).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_read_words_le(
    src_bytes: *const u8,
    dst_words: *mut u32,
    word_count: i32,
) -> i32 {
    if src_bytes.is_null() || dst_words.is_null() || word_count < 0 {
        return -1;
    }
    let n = word_count as usize;
    if n == 0 {
        return 0;
    }
    #[cfg(target_endian = "little")]
    unsafe {
        std::ptr::copy_nonoverlapping(src_bytes, dst_words as *mut u8, n * 4);
    }
    #[cfg(target_endian = "big")]
    unsafe {
        for i in 0..n {
            let b = std::slice::from_raw_parts(src_bytes.add(i * 4), 4);
            *dst_words.add(i) = u32::from_le_bytes([b[0], b[1], b[2], b[3]]);
        }
    }
    0
}
}

ffi_export! { -1;
/// Bulk cuboid block-state pair extraction from packed bit-array words + pre-packed `i64` palette pairs.
/// Returns 0 on success, -1 on invalid arguments/bounds, -3 if any cell index is out of palette range.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_fill_pairs_cuboid(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    is_pow2: i32,
    palette_pairs_ptr: *const i64,
    palette_len: i32,
    x0: i32,
    y0: i32,
    z0: i32,
    x1: i32,
    y1: i32,
    z1: i32,
    out_ptr: *mut i64,
    out_len: i32,
    base: i32,
    stride_x: i32,
    stride_z: i32,
) -> i32 {
    if src_words_ptr.is_null()
        || palette_pairs_ptr.is_null()
        || out_ptr.is_null()
        || src_words_len <= 0
        || palette_len <= 0
        || out_len <= 0
        || src_bits <= 0
        || src_bits > 16
        || x0 < 0
        || y0 < 0
        || z0 < 0
        || x1 > 15
        || y1 > 15
        || z1 > 15
        || x0 > x1
        || y0 > y1
        || z0 > z1
        || base < 0
        || stride_x < 0
        || stride_z < 0
    {
        return -1;
    }
    let max_out_idx = (base as i64)
        + ((x1 - x0) as i64) * (stride_x as i64)
        + ((z1 - z0) as i64) * (stride_z as i64)
        + ((y1 - y0) as i64);
    if max_out_idx < 0 || max_out_idx >= (out_len as i64) {
        return -1;
    }

    let words = unsafe { std::slice::from_raw_parts(src_words_ptr, src_words_len as usize) };
    let pairs = unsafe { std::slice::from_raw_parts(palette_pairs_ptr, palette_len as usize) };
    let out = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_len as usize) };
    let pal_len = palette_len as usize;
    let bits = src_bits as u32;
    let mask = ((1u64 << bits) - 1) as u32;

    if is_pow2 != 0 && bits.is_power_of_two() {
        let bits_log2 = bits.trailing_zeros();
        let max_cell = ((x1 as usize) << 8) | ((z1 as usize) << 4) | (y1 as usize);
        if ((max_cell << bits_log2) >> 5) >= words.len() {
            return -3;
        }
        let full_pal = bits < 32 && pal_len >= (1usize << bits);

        // Specialized unrolled full-Y-column kernels (y0 == 0 && y1 == 15) for standard section widths.
        if y0 == 0 && y1 == 15 {
            if bits == 4 {
                for x in x0..=x1 {
                    let x_w = (x as usize) << 5;
                    let x_out = (base + (x - x0) * stride_x) as usize;
                    for z in z0..=z1 {
                        let w_idx = x_w | ((z as usize) << 1);
                        let idx = x_out + ((z - z0) * stride_z) as usize;
                        let w0 = unsafe { *words.get_unchecked(w_idx) };
                        let w1 = unsafe { *words.get_unchecked(w_idx + 1) };
                        if full_pal {
                            unsafe {
                                *out.get_unchecked_mut(idx) = *pairs.get_unchecked((w0 & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 1) = *pairs.get_unchecked(((w0 >> 4) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 2) = *pairs.get_unchecked(((w0 >> 8) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 3) = *pairs.get_unchecked(((w0 >> 12) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 4) = *pairs.get_unchecked(((w0 >> 16) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 5) = *pairs.get_unchecked(((w0 >> 20) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 6) = *pairs.get_unchecked(((w0 >> 24) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 7) = *pairs.get_unchecked((w0 >> 28) as usize);
                                *out.get_unchecked_mut(idx + 8) = *pairs.get_unchecked((w1 & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 9) = *pairs.get_unchecked(((w1 >> 4) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 10) = *pairs.get_unchecked(((w1 >> 8) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 11) = *pairs.get_unchecked(((w1 >> 12) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 12) = *pairs.get_unchecked(((w1 >> 16) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 13) = *pairs.get_unchecked(((w1 >> 20) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 14) = *pairs.get_unchecked(((w1 >> 24) & 0xF) as usize);
                                *out.get_unchecked_mut(idx + 15) = *pairs.get_unchecked((w1 >> 28) as usize);
                            }
                        } else {
                            let mut cur = w0;
                            for k in 0..8usize {
                                let local = (cur & 0xF) as usize;
                                if local >= pal_len {
                                    return -3;
                                }
                                unsafe { *out.get_unchecked_mut(idx + k) = *pairs.get_unchecked(local) };
                                cur >>= 4;
                            }
                            cur = w1;
                            for k in 8..16usize {
                                let local = (cur & 0xF) as usize;
                                if local >= pal_len {
                                    return -3;
                                }
                                unsafe { *out.get_unchecked_mut(idx + k) = *pairs.get_unchecked(local) };
                                cur >>= 4;
                            }
                        }
                    }
                }
                return 0;
            }
            if bits == 2 {
                for x in x0..=x1 {
                    let x_w = (x as usize) << 4;
                    let x_out = (base + (x - x0) * stride_x) as usize;
                    for z in z0..=z1 {
                        let mut cur = unsafe { *words.get_unchecked(x_w | (z as usize)) };
                        let idx = x_out + ((z - z0) * stride_z) as usize;
                        if full_pal {
                            for k in 0..16usize {
                                unsafe {
                                    *out.get_unchecked_mut(idx + k) = *pairs.get_unchecked((cur & 3) as usize);
                                }
                                cur >>= 2;
                            }
                        } else {
                            for k in 0..16usize {
                                let local = (cur & 3) as usize;
                                if local >= pal_len {
                                    return -3;
                                }
                                unsafe {
                                    *out.get_unchecked_mut(idx + k) = *pairs.get_unchecked(local);
                                }
                                cur >>= 2;
                            }
                        }
                    }
                }
                return 0;
            }
            if bits == 1 {
                let p0 = pairs[0];
                let diff = if pal_len >= 2 { p0 ^ pairs[1] } else { 0 };
                for x in x0..=x1 {
                    let x_w = (x as usize) << 3;
                    let x_out = (base + (x - x0) * stride_x) as usize;
                    for z in z0..=z1 {
                        let w = unsafe { *words.get_unchecked(x_w | ((z as usize) >> 1)) };
                        let half = (w >> (((z as usize) & 1) << 4)) & 0xFFFF;
                        let idx = x_out + ((z - z0) * stride_z) as usize;
                        if pal_len == 1 {
                            if half != 0 {
                                return -3;
                            }
                            for k in 0..16usize {
                                unsafe { *out.get_unchecked_mut(idx + k) = p0 };
                            }
                        } else {
                            for k in 0..16usize {
                                let bit_mask = -(((half >> k) & 1) as i64);
                                unsafe {
                                    *out.get_unchecked_mut(idx + k) = p0 ^ (diff & bit_mask);
                                }
                            }
                        }
                    }
                }
                return 0;
            }
        }

        // Arbitrary sub-column streaming for power-of-two bit widths (1, 2, 4, 8, 16) with zero divisions.
        let epw = 32usize >> bits_log2;
        for x in x0..=x1 {
            let x_base = (x as usize) << 8;
            let x_out = (base + (x - x0) * stride_x) as usize;
            for z in z0..=z1 {
                let start_cell = x_base | ((z as usize) << 4) | (y0 as usize);
                let mut idx = x_out + ((z - z0) * stride_z) as usize;
                let bit_idx = start_cell << bits_log2;
                let mut w_idx = bit_idx >> 5;
                let slot0 = (bit_idx & 31) >> bits_log2;
                let mut word = unsafe { *words.get_unchecked(w_idx) } >> ((slot0 as u32) << bits_log2);
                let mut rem_in_word = epw - slot0;
                let mut y = y0;
                loop {
                    let local = (word & mask) as usize;
                    if !full_pal && local >= pal_len {
                        return -3;
                    }
                    unsafe {
                        *out.get_unchecked_mut(idx) = *pairs.get_unchecked(local);
                    }
                    if y == y1 {
                        break;
                    }
                    y += 1;
                    idx += 1;
                    rem_in_word -= 1;
                    if rem_in_word == 0 {
                        w_idx += 1;
                        word = unsafe { *words.get_unchecked(w_idx) };
                        rem_in_word = epw;
                    } else {
                        word >>= bits;
                    }
                }
            }
        }
        return 0;
    }

    let epw = (32 / bits) as usize;
    if epw == 0 {
        return -1;
    }
    if is_pow2 != 0 && (32 % bits) != 0 {
        // Non-dividing pow2 layout fallback (unreachable for standard 1/2/4/8/16 pow2 bit arrays).
        for x in x0..=x1 {
            let x_base = (x as usize) << 8;
            let x_out = (base + (x - x0) * stride_x) as usize;
            for z in z0..=z1 {
                let xz_base = x_base | ((z as usize) << 4);
                let mut idx = x_out + ((z - z0) * stride_z) as usize;
                for y in y0..=y1 {
                    let cell = xz_base | (y as usize);
                    let bit_idx = cell * (bits as usize);
                    let w_idx = bit_idx >> 5;
                    let w_off = (bit_idx & 31) as u32;
                    if w_idx >= words.len() {
                        return -3;
                    }
                    let local = ((words[w_idx] >> w_off) & mask) as usize;
                    if local >= pal_len {
                        return -3;
                    }
                    unsafe {
                        *out.get_unchecked_mut(idx) = *pairs.get_unchecked(local);
                    }
                    idx += 1;
                }
            }
        }
        return 0;
    }

    // PaddedBitArray (3, 5, 6 bits -> epw = 10, 6, 5) or non-pow2 flag: constant-specialized div/rem.
    let max_cell = ((x1 as usize) << 8) | ((z1 as usize) << 4) | (y1 as usize);
    if (max_cell / epw) >= words.len() {
        return -3;
    }
    let full_pal = bits < 32 && pal_len >= (1usize << bits);
    for x in x0..=x1 {
        let x_base = (x as usize) << 8;
        let x_out = (base + (x - x0) * stride_x) as usize;
        for z in z0..=z1 {
            let start_cell = (x_base | ((z as usize) << 4) | (y0 as usize)) as u32;
            let mut idx = x_out + ((z - z0) * stride_z) as usize;
            let (w0, s0) = match bits {
                3 => ((start_cell / 10) as usize, (start_cell % 10) as usize),
                5 => ((start_cell / 6) as usize, (start_cell % 6) as usize),
                6 => ((start_cell / 5) as usize, (start_cell % 5) as usize),
                _ => ((start_cell as usize) / epw, (start_cell as usize) % epw),
            };
            let mut w_idx = w0;
            let mut word = unsafe { *words.get_unchecked(w_idx) } >> ((s0 as u32) * bits);
            let mut rem_in_word = epw - s0;
            let mut y = y0;
            loop {
                let local = (word & mask) as usize;
                if !full_pal && local >= pal_len {
                    return -3;
                }
                unsafe {
                    *out.get_unchecked_mut(idx) = *pairs.get_unchecked(local);
                }
                if y == y1 {
                    break;
                }
                y += 1;
                idx += 1;
                rem_in_word -= 1;
                if rem_in_word == 0 {
                    w_idx += 1;
                    word = unsafe { *words.get_unchecked(w_idx) };
                    rem_in_word = epw;
                } else {
                    word >>= bits;
                }
            }
        }
    }
    0
}
}

/// Shared Pass-2 repacker writing `out_word_count` little-endian `u32` words (`out_word_count * 4` bytes)
/// using AVX2/NEON/BMI2/LUT specialized paths when applicable and zeroing all padding bits.
#[inline]
#[allow(clippy::too_many_arguments)]
fn repack_mapped_cells_le(
    src_words: &[u32],
    src_bits_u: u32,
    src_entries: usize,
    src_mask: u32,
    mapped_index: &[i32],
    pal_len: usize,
    dst_bits_u: u32,
    dst_entries: usize,
    out_word_count: usize,
    check_bounds: bool,
    out_bytes: &mut [u8],
) -> bool {
    debug_assert_eq!(out_bytes.len(), out_word_count * 4);
    if src_bits_u == 4 && dst_bits_u == 4 && pal_len <= 16 {
        let mut lut = [0u8; 16];
        for k in 0..pal_len {
            lut[k] = mapped_index[k].max(0) as u8;
        }
        let eff_pal = if check_bounds { pal_len as u8 } else { 16 };
        return repack_4bit_lut_simd(src_words, &lut, eff_pal, out_bytes);
    }
    if src_bits_u == 2 && dst_bits_u == 2 && pal_len <= 4 {
        let mut lut = [0u8; 4];
        for k in 0..pal_len {
            lut[k] = mapped_index[k].max(0) as u8;
        }
        let eff_pal = if check_bounds { pal_len as u8 } else { 4 };
        return repack_2bit_lut_simd(src_words, &lut, eff_pal, out_bytes);
    }
    if src_bits_u == 1 && dst_bits_u == 2 && pal_len <= 2 {
        let m0 = mapped_index[0].max(0) as u8;
        let m1 = if pal_len > 1 { mapped_index[1].max(0) as u8 } else { 0 };
        return repack_1to2_simd(src_words, m0, m1, check_bounds && pal_len == 1, out_bytes);
    }
    if src_bits_u == 4 && dst_bits_u == 2 && pal_len <= 16 {
        let mut lut = [0u8; 16];
        for k in 0..pal_len {
            lut[k] = mapped_index[k].max(0) as u8;
        }
        let eff_pal = if check_bounds { pal_len as u8 } else { 16 };
        return repack_4to2_lut_simd(src_words, &lut, eff_pal, out_bytes);
    }
    if src_bits_u == 3 && dst_bits_u == 3 && pal_len <= 8 {
        return repack_3bit_pair_lut(src_words, mapped_index, pal_len, check_bounds, out_bytes);
    }
    if src_bits_u == 5 && dst_bits_u == 5 && pal_len <= 32 {
        return repack_5bit_unrolled(src_words, mapped_index, pal_len, check_bounds, out_bytes);
    }
    if src_bits_u == 6 && dst_bits_u == 6 && pal_len <= 64 {
        return repack_6bit_unrolled(src_words, mapped_index, pal_len, check_bounds, out_bytes);
    }
    if src_bits_u == 8 && dst_bits_u == 8 && pal_len <= 256 {
        return repack_8bit_lut(src_words, mapped_index, pal_len, check_bounds, out_bytes);
    }
    if src_bits_u == dst_bits_u {
        let mut remaining_cells = SECTION_SIZE;
        let mut pos = 0usize;
        for &sw in src_words {
            let mut word = sw;
            let count = remaining_cells.min(src_entries);
            let mut out_word = 0u32;
            let mut shift = 0u32;
            for _ in 0..count {
                let local = (word & src_mask) as usize;
                word >>= src_bits_u;
                if check_bounds && local >= pal_len {
                    return false;
                }
                let mapped = mapped_index[local].max(0) as u32;
                out_word |= mapped << shift;
                shift += dst_bits_u;
            }
            out_bytes[pos..pos + 4].copy_from_slice(&out_word.to_le_bytes());
            pos += 4;
            remaining_cells -= count;
        }
        return true;
    }

    let mut src_word_idx = 0usize;
    let mut src_slot = 0usize;
    let mut src_word = src_words[0];
    let mut c_idx = 0usize;
    let mut pos = 0usize;
    for _ in 0..out_word_count {
        let mut out_word = 0u32;
        let mut dst_shift = 0u32;
        let limit = SECTION_SIZE.min(c_idx + dst_entries);
        while c_idx < limit {
            if src_slot == src_entries {
                src_word_idx += 1;
                src_word = src_words[src_word_idx];
                src_slot = 0;
            }
            let local = (src_word & src_mask) as usize;
            src_word >>= src_bits_u;
            src_slot += 1;
            if check_bounds && local >= pal_len {
                return false;
            }
            out_word |= (mapped_index[local].max(0) as u32) << dst_shift;
            dst_shift += dst_bits_u;
            c_idx += 1;
        }
        out_bytes[pos..pos + 4].copy_from_slice(&out_word.to_le_bytes());
        pos += 4;
    }
    true
}

#[inline]
fn valid_section_width(bits: i32) -> Option<(u32, usize, usize)> {
    match bits {
        1 => Some((1, 32, 128)),
        2 => Some((2, 16, 256)),
        3 => Some((3, 10, 410)),
        4 => Some((4, 8, 512)),
        5 => Some((5, 6, 683)),
        6 => Some((6, 5, 820)),
        8 => Some((8, 4, 1024)),
        16 => Some((16, 2, 2048)),
        _ => None,
    }
}

#[inline(always)]
fn repack_grow_const<const SB: u32, const SE: usize, const DB: u32, const DE: usize>(
    src: &[u32],
    dst: &mut [u32],
) {
    let smask = ((1u64 << SB) - 1) as u32;
    let mut wi = 0usize;
    let mut si = 0usize;
    let mut sw = src[0];
    let mut cell = 0usize;
    for out_slot in dst.iter_mut() {
        let mut ow = 0u32;
        let rem = SECTION_SIZE - cell;
        if rem >= DE {
            for k in 0..DE {
                if si == SE {
                    wi += 1;
                    sw = src[wi];
                    si = 0;
                }
                let v = sw & smask;
                sw >>= SB;
                si += 1;
                ow |= v << ((k as u32) * DB);
            }
            cell += DE;
        } else {
            for k in 0..rem {
                if si == SE {
                    wi += 1;
                    sw = src[wi];
                    si = 0;
                }
                let v = sw & smask;
                sw >>= SB;
                si += 1;
                ow |= v << ((k as u32) * DB);
            }
            cell = SECTION_SIZE;
        }
        *out_slot = ow;
    }
}

ffi_export! { -1;
/// Transcodes all 4,096 16x16x16 section indices from `src_bits` (`{1,2,3,4,5,6,8,16}`)
/// into `dst_bits` (`{1,2,3,4,5,6,8,16}`) for `StateBlockStorage.grow` and
/// `PalettedBlockStorage.onResize`, zeroing all unused PaddedBitArray and tail bits.
///
/// Returns `0` on success, `-1` on invalid arguments/aliasing, `-3` if `dst_bits < src_bits`
/// and any cell value exceeds `(1 << dst_bits) - 1`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_repack_words(
    src_ptr: *const u32,
    src_len: i32,
    src_bits: i32,
    dst_ptr: *mut u32,
    dst_len: i32,
    dst_bits: i32,
) -> i32 {
    if src_ptr.is_null() || dst_ptr.is_null() || (src_ptr as usize) == (dst_ptr as usize) {
        return -1;
    }
    let Some((sb, se, swords)) = valid_section_width(src_bits) else {
        return -1;
    };
    let Some((db, de, dwords)) = valid_section_width(dst_bits) else {
        return -1;
    };
    if src_len < (swords as i32) || dst_len < (dwords as i32) {
        return -1;
    }
    let src = unsafe { std::slice::from_raw_parts(src_ptr, swords) };
    let dst = unsafe { std::slice::from_raw_parts_mut(dst_ptr, dwords) };

    if sb == db {
        dst.copy_from_slice(src);
        if (32 % db) != 0 {
            let word_mask = (1u32 << ((de as u32) * db)) - 1;
            for w in dst.iter_mut() {
                *w &= word_mask;
            }
        }
        let tail_cells = SECTION_SIZE % de;
        if tail_cells != 0 {
            let tail_mask = (1u32 << ((tail_cells as u32) * db)) - 1;
            if let Some(last) = dst.last_mut() {
                *last &= tail_mask;
            }
        }
        return 0;
    }

    match (sb, db) {
        (1, 2) => {
            #[cfg(target_arch = "x86_64")]
            {
                if std::arch::is_x86_feature_detected!("bmi2") {
                    for (i, &sw) in src.iter().enumerate() {
                        let out64 = unsafe { std::arch::x86_64::_pdep_u64(sw as u64, 0x5555_5555_5555_5555) };
                        dst[i * 2] = out64 as u32;
                        dst[i * 2 + 1] = (out64 >> 32) as u32;
                    }
                    return 0;
                }
            }
            for (i, &sw) in src.iter().enumerate() {
                let mut x = sw as u64;
                x = (x | (x << 16)) & 0x0000_FFFF_0000_FFFF;
                x = (x | (x << 8)) & 0x00FF_00FF_00FF_00FF;
                x = (x | (x << 4)) & 0x0F0F_0F0F_0F0F_0F0F;
                x = (x | (x << 2)) & 0x3333_3333_3333_3333;
                x = (x | (x << 1)) & 0x5555_5555_5555_5555;
                dst[i * 2] = x as u32;
                dst[i * 2 + 1] = (x >> 32) as u32;
            }
            return 0;
        }
        (2, 4) => {
            for (i, &sw) in src.iter().enumerate() {
                let mut x = sw as u64;
                x = (x | (x << 16)) & 0x0000_FFFF_0000_FFFF;
                x = (x | (x << 8)) & 0x00FF_00FF_00FF_00FF;
                x = (x | (x << 4)) & 0x0F0F_0F0F_0F0F_0F0F;
                x = (x | (x << 2)) & 0x3333_3333_3333_3333;
                dst[i * 2] = x as u32;
                dst[i * 2 + 1] = (x >> 32) as u32;
            }
            return 0;
        }
        (4, 8) => {
            for (i, &sw) in src.iter().enumerate() {
                let mut x = sw as u64;
                x = (x | (x << 16)) & 0x0000_FFFF_0000_FFFF;
                x = (x | (x << 8)) & 0x00FF_00FF_00FF_00FF;
                x = (x | (x << 4)) & 0x0F0F_0F0F_0F0F_0F0F;
                dst[i * 2] = x as u32;
                dst[i * 2 + 1] = (x >> 32) as u32;
            }
            return 0;
        }
        (8, 16) => {
            for (i, &sw) in src.iter().enumerate() {
                let mut x = sw as u64;
                x = (x | (x << 16)) & 0x0000_FFFF_0000_FFFF;
                x = (x | (x << 8)) & 0x00FF_00FF_00FF_00FF;
                dst[i * 2] = x as u32;
                dst[i * 2 + 1] = (x >> 32) as u32;
            }
            return 0;
        }
        (2, 3) => {
            repack_grow_const::<2, 16, 3, 10>(src, dst);
            return 0;
        }
        (3, 4) => {
            repack_grow_const::<3, 10, 4, 8>(src, dst);
            return 0;
        }
        (4, 5) => {
            repack_grow_const::<4, 8, 5, 6>(src, dst);
            return 0;
        }
        (5, 6) => {
            repack_grow_const::<5, 6, 6, 5>(src, dst);
            return 0;
        }
        (6, 8) => {
            repack_grow_const::<6, 5, 8, 4>(src, dst);
            return 0;
        }
        _ => {}
    }

    let smask = ((1u64 << sb) - 1) as u32;
    let dmask = ((1u64 << db) - 1) as u32;
    let check_narrow = db < sb;
    let mut wi = 0usize;
    let mut si = 0usize;
    let mut sw = src[0];
    let mut cell = 0usize;
    for out_slot in dst.iter_mut() {
        let mut ow = 0u32;
        let mut dshift = 0u32;
        let limit = SECTION_SIZE.min(cell + de);
        while cell < limit {
            if si == se {
                wi += 1;
                sw = src[wi];
                si = 0;
            }
            let v = sw & smask;
            sw >>= sb;
            si += 1;
            if check_narrow && v > dmask {
                return -3;
            }
            ow |= v << dshift;
            dshift += db;
            cell += 1;
        }
        *out_slot = ow;
    }
    0
}
}

ffi_export! { -1;
/// Two-pass Rust section palette compaction for `StateBlockStorage.compressLocked()`.
///
/// Invariants matching Java `StateBlockStorage.compressLocked()`:
/// - Entry `0` is always retained at new palette index `0` even if unused by any cell.
/// - All other entries are ordered by first cell encounter across `0..4096`.
/// - Equivalent old palette entries (`equivalence[old] == canonical_first_old`) merge to the
///   same compacted slot while `dst_order[new_slot]` records the exact first-used old index.
/// - Target bit-width is minimum `V2` (`select_network_version(new_pal_len)`).
///
/// Returns `new_palette_len` (`>= 1`) on success, `-1` on invalid arguments, or `-3` on
/// corrupt cell index (`local >= palette_len`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_compact_section(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    equivalence_ptr: *const i32,
    palette_len: i32,
    dst_words_ptr: *mut u32,
    dst_words_cap: i32,
    dst_order_ptr: *mut i32,
    dst_order_cap: i32,
) -> i32 {
    if src_words_ptr.is_null()
        || equivalence_ptr.is_null()
        || dst_words_ptr.is_null()
        || dst_order_ptr.is_null()
        || (src_words_ptr as usize) == (dst_words_ptr as usize)
        || palette_len <= 0
        || palette_len > 65536
        || dst_words_cap < 2048
    {
        return -1;
    }
    let Some((src_bits_u, src_entries, needed_words)) = valid_section_width(src_bits) else {
        return -1;
    };
    if src_words_len < (needed_words as i32) {
        return -1;
    }
    let pal_len = palette_len as usize;
    let max_possible_new = pal_len.min(SECTION_SIZE + 1);
    if dst_order_cap < (max_possible_new as i32) {
        return -1;
    }

    let src_words = unsafe { std::slice::from_raw_parts(src_words_ptr, needed_words) };
    let equivalence = unsafe { std::slice::from_raw_parts(equivalence_ptr, pal_len) };
    let dst_words = unsafe { std::slice::from_raw_parts_mut(dst_words_ptr, dst_words_cap as usize) };
    let dst_order = unsafe { std::slice::from_raw_parts_mut(dst_order_ptr, dst_order_cap as usize) };
    let src_mask = ((1u64 << src_bits_u) - 1) as u32;

    let c0 = equivalence[0];
    if c0 < 0 || (c0 as usize) >= pal_len {
        return -1;
    }

    CHUNK_SCRATCH.with(|cell| {
        let mut sc = cell.borrow_mut();
        sc.reset_compact(pal_len);
        sc.net_index[0] = 0;
        sc.canon_slot[c0 as usize] = 0;
        dst_order[0] = 0;
        let mut new_pal_len = 1usize;
        let mut remaining = pal_len - 1;

        let mut cell_idx = 0usize;
        let mut prev_full_word: Option<u32> = None;
        if remaining > 0 {
            'discover: for &sw in src_words {
                let limit = SECTION_SIZE.min(cell_idx + src_entries);
                let is_full_word = limit - cell_idx == src_entries;
                if is_full_word && prev_full_word == Some(sw) {
                    cell_idx = limit;
                    continue;
                }
                let mut word = sw;
                while cell_idx < limit {
                    let local = (word & src_mask) as usize;
                    word >>= src_bits_u;
                    if local >= pal_len {
                        return -3;
                    }
                    if sc.net_index[local] < 0 {
                        let canon = equivalence[local];
                        if canon < 0 || (canon as usize) >= pal_len {
                            return -1;
                        }
                        let cu = canon as usize;
                        let mut slot = sc.canon_slot[cu];
                        if slot < 0 {
                            slot = new_pal_len as i32;
                            sc.canon_slot[cu] = slot;
                            dst_order[new_pal_len] = local as i32;
                            new_pal_len += 1;
                        }
                        sc.net_index[local] = slot;
                        remaining -= 1;
                        if remaining == 0 {
                            break 'discover;
                        }
                    }
                    cell_idx += 1;
                }
                if is_full_word {
                    prev_full_word = Some(sw);
                }
            }
        }

        let bounds_proven =
            (remaining > 0 && pal_len > 1) || (src_bits_u < 32 && pal_len >= (1usize << src_bits_u));
        let (dst_bits, dst_entries, out_word_count) = select_network_version(new_pal_len);
        let dst_bits_u = dst_bits as u32;
        let check_bounds = !bounds_proven;

        #[cfg(target_endian = "little")]
        {
            let out_bytes = unsafe {
                std::slice::from_raw_parts_mut(
                    dst_words.as_mut_ptr() as *mut u8,
                    out_word_count * 4,
                )
            };
            if !repack_mapped_cells_le(
                src_words,
                src_bits_u,
                src_entries,
                src_mask,
                sc.net_index.as_slice(),
                pal_len,
                dst_bits_u,
                dst_entries,
                out_word_count,
                check_bounds,
                out_bytes,
            ) {
                return -3;
            }
        }
        #[cfg(target_endian = "big")]
        {
            let mut tmp_bytes = vec![0u8; out_word_count * 4];
            if !repack_mapped_cells_le(
                src_words,
                src_bits_u,
                src_entries,
                src_mask,
                sc.net_index.as_slice(),
                pal_len,
                dst_bits_u,
                dst_entries,
                out_word_count,
                check_bounds,
                &mut tmp_bytes,
            ) {
                return -3;
            }
            for i in 0..out_word_count {
                let b = &tmp_bytes[i * 4..i * 4 + 4];
                dst_words[i] = u32::from_le_bytes([b[0], b[1], b[2], b[3]]);
            }
        }

        new_pal_len as i32
    })
}
}

ffi_export! { -1;
/// Single-pass section block-light seeding for `LevelDBChunk.populateBlockLight()`.
///
/// Scans cells in exact `x = 0..15 -> z = 0..15 -> ly = ly_lo..=ly_hi` FIFO order
/// (which coincides with sequential cell index `(x << 8) | (z << 4) | ly`!), writes emitted
/// light nibbles `> 0` into `bl_io[0..2048]`, and appends packed coordinates
/// `((y_offset_from_min + ly) << 8) | (z << 4) | x` where resulting light `> 1` into `out_queue`.
///
/// Supports both `src_bits == 0` (`SingletonBitArray` via `singleton_idx`) and packed widths
/// `{1, 2, 3, 4, 5, 6, 8, 16}`. Writes `out_meta[0] = queue_len`, `out_meta[1] = modified`.
/// Returns `0` on success, `-1` on invalid arguments, `-3` on corrupt cell index.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_seed_blocklight(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    singleton_idx: i32,
    pal_emission_ptr: *const u8,
    pal_len: i32,
    ly_lo: i32,
    ly_hi: i32,
    y_offset_from_min: i32,
    has_existing_bl: i32,
    bl_io_ptr: *mut u8,
    out_queue_ptr: *mut i32,
    out_meta_ptr: *mut i32,
) -> i32 {
    if pal_emission_ptr.is_null()
        || bl_io_ptr.is_null()
        || out_queue_ptr.is_null()
        || out_meta_ptr.is_null()
        || pal_len <= 0
        || ly_lo < 0
        || ly_hi > 15
        || ly_lo > ly_hi
    {
        return -1;
    }
    let plen = pal_len as usize;
    let pal_emission = unsafe { std::slice::from_raw_parts(pal_emission_ptr, plen) };
    let bl_io = unsafe { std::slice::from_raw_parts_mut(bl_io_ptr, 2048) };
    let out_queue = unsafe { std::slice::from_raw_parts_mut(out_queue_ptr, SECTION_SIZE) };
    let out_meta = unsafe { std::slice::from_raw_parts_mut(out_meta_ptr, 2) };
    let y_lo = ly_lo as usize;
    let y_hi = ly_hi as usize;

    let mut queue_len = 0usize;
    let mut modified = 0i32;

    if src_bits == 0 {
        if singleton_idx < 0 || (singleton_idx as usize) >= plen {
            return -3;
        }
        let emitted = pal_emission[singleton_idx as usize] & 0x0F;
        if emitted == 0 && has_existing_bl == 0 {
            out_meta[0] = 0;
            out_meta[1] = 0;
            return 0;
        }
        for x in 0..16usize {
            let shift = (x & 1) << 2;
            let nmask = !(0x0Fu8 << shift);
            for z in 0..16usize {
                let xz_nib = (z << 3) | (x >> 1);
                for ly in y_lo..=y_hi {
                    let b_idx = (ly << 7) | xz_nib;
                    let cur_nib = if emitted > 0 {
                        modified = 1;
                        bl_io[b_idx] = (bl_io[b_idx] & nmask) | (emitted << shift);
                        emitted
                    } else {
                        (bl_io[b_idx] >> shift) & 0x0F
                    };
                    if cur_nib > 1 {
                        out_queue[queue_len] =
                            ((y_offset_from_min + (ly as i32)) << 8) | ((z as i32) << 4) | (x as i32);
                        queue_len += 1;
                    }
                }
            }
        }
        out_meta[0] = queue_len as i32;
        out_meta[1] = modified;
        return 0;
    }

    if src_words_ptr.is_null() {
        return -1;
    }
    let Some((bits, epw, needed_words)) = valid_section_width(src_bits) else {
        return -1;
    };
    if src_words_len < (needed_words as i32) {
        return -1;
    }
    let src_words = unsafe { std::slice::from_raw_parts(src_words_ptr, needed_words) };
    let mask = ((1u64 << bits) - 1) as u32;
    let full_y = y_lo == 0 && y_hi == 15;
    let can_skip_zero_words = full_y && has_existing_bl == 0 && (pal_emission[0] & 0x0F) == 0;
    let full_pal = bits < 32 && plen >= (1usize << bits);

    let mut cell = 0usize;
    for &sw in src_words {
        let limit = SECTION_SIZE.min(cell + epw);
        if can_skip_zero_words && sw == 0 {
            cell = limit;
            continue;
        }
        let mut word = sw;
        while cell < limit {
            let local = (word & mask) as usize;
            word >>= bits;
            let ly = cell & 15;
            if full_y || (ly >= y_lo && ly <= y_hi) {
                if !full_pal && local >= plen {
                    return -3;
                }
                let emitted = pal_emission[local] & 0x0F;
                if emitted > 0 || has_existing_bl != 0 {
                    let x = cell >> 8;
                    let z = (cell >> 4) & 15;
                    let b_idx = (ly << 7) | (z << 3) | (x >> 1);
                    let shift = (x & 1) << 2;
                    let cur_nib = if emitted > 0 {
                        modified = 1;
                        bl_io[b_idx] = (bl_io[b_idx] & !(0x0Fu8 << shift)) | (emitted << shift);
                        emitted
                    } else {
                        (bl_io[b_idx] >> shift) & 0x0F
                    };
                    if cur_nib > 1 {
                        out_queue[queue_len] =
                            ((y_offset_from_min + (ly as i32)) << 8) | ((z as i32) << 4) | (x as i32);
                        queue_len += 1;
                    }
                }
            }
            cell += 1;
        }
    }

    out_meta[0] = queue_len as i32;
    out_meta[1] = modified;
    0
}
}

#[inline(always)]
fn write_sky_nibble(sky_io: &mut [u8; 2048], x: usize, ly: usize, z: usize, val: u8) {
    let idx = (ly << 7) | (z << 3) | (x >> 1);
    let shift = (x & 1) << 2;
    sky_io[idx] = (sky_io[idx] & !(0x0Fu8 << shift)) | ((val & 0x0F) << shift);
}

ffi_export! { -1;
/// Top-down section sky-light propagation kernel for isolated `LightPopulationTask` snapshots.
///
/// Carries `next_light[256]`, `next_decrease[256]`, and `zero_top[256]` across sections
/// from `maxSecY` down to `minSecY` with exact cumulative attenuation semantics:
/// `pal_atten[local] == 255` denotes an opaque block (`next_light = 0` after emitting current light),
/// and `0..=15` denotes transparent step increment (`next_decrease += step`).
///
/// Stages column state on stack and commits to `next_light`/`next_decrease`/`zero_top` only after
/// the entire section succeeds, so a `-3` corrupt-index return never partially mutates state.
///
/// Returns non-negative status mask on success:
/// - bit 0 (`1`): `is_empty_section != 0` and at least one cell wrote `0 < light < 15`
/// - bit 1 (`2`): `is_empty_section == 0` and at least one cell wrote sky light
/// - bit 2 (`4`): at least one column recorded a new `zero_top` in this section
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_populate_skylight(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    singleton_idx: i32,
    skip_above_top: i32,
    is_empty_section: i32,
    pal_atten_ptr: *const u8,
    pal_len: i32,
    top_ptr: *const i32,
    sec_bottom: i32,
    local_lo: i32,
    local_hi: i32,
    next_light_ptr: *mut i32,
    next_decrease_ptr: *mut i32,
    zero_top_ptr: *mut i32,
    sky_io_ptr: *mut u8,
) -> i32 {
    if top_ptr.is_null()
        || pal_atten_ptr.is_null()
        || next_light_ptr.is_null()
        || next_decrease_ptr.is_null()
        || zero_top_ptr.is_null()
        || sky_io_ptr.is_null()
        || pal_len <= 0
        || local_lo < 0
        || local_hi > 15
        || local_lo > local_hi
    {
        return -1;
    }

    let atten_slice = unsafe { std::slice::from_raw_parts(pal_atten_ptr, pal_len as usize) };
    let (words_opt, bits_u, epw, is_pow2, mask, pal_atten): (
        Option<&[u32]>,
        u32,
        usize,
        bool,
        u32,
        &[u8],
    ) = if is_empty_section != 0 {
        (None, 0, 0, false, 0, atten_slice)
    } else if src_bits == 0 {
        if singleton_idx < 0 || (singleton_idx as usize) >= atten_slice.len() {
            return -3;
        }
        (None, 0, 0, false, 0, atten_slice)
    } else {
        if src_words_ptr.is_null() {
            return -1;
        }
        let Some((b, e, nw)) = valid_section_width(src_bits) else {
            return -1;
        };
        if src_words_len < (nw as i32) {
            return -1;
        }
        let sw = unsafe { std::slice::from_raw_parts(src_words_ptr, nw) };
        (Some(sw), b, e, b.is_power_of_two(), ((1u64 << b) - 1) as u32, atten_slice)
    };

    let top = unsafe { std::slice::from_raw_parts(top_ptr, 256) };
    let next_light_io = unsafe { std::slice::from_raw_parts_mut(next_light_ptr, 256) };
    let next_decrease_io = unsafe { std::slice::from_raw_parts_mut(next_decrease_ptr, 256) };
    let zero_top_io = unsafe { std::slice::from_raw_parts_mut(zero_top_ptr, 256) };
    let sky_io_slice = unsafe { std::slice::from_raw_parts_mut(sky_io_ptr, 2048) };

    let mut nl_stage = [0i32; 256];
    let mut nd_stage = [0i32; 256];
    let mut zt_stage = [0i32; 256];
    let mut sky_stage = [0u8; 2048];
    nl_stage.copy_from_slice(next_light_io);
    nd_stage.copy_from_slice(next_decrease_io);
    zt_stage.copy_from_slice(zero_top_io);
    sky_stage.copy_from_slice(sky_io_slice);

    let plen = pal_atten.len();
    let full_pal = bits_u > 0 && bits_u < 32 && plen >= (1usize << bits_u);
    let bits_log2 = if is_pow2 { bits_u.trailing_zeros() } else { 0 };
    let mut status = 0i32;

    for z in 0..16usize {
        for x in 0..16usize {
            let col = (z << 4) | x;
            let local_top = i64::from(top[col]) - i64::from(sec_bottom);

            // 1. Cells strictly above `top_y`
            if skip_above_top == 0 && is_empty_section == 0 {
                let above_lo = i64::from(local_lo).max(local_top + 1);
                if above_lo <= i64::from(local_hi) {
                    for ly in (above_lo as usize)..=(local_hi as usize) {
                        write_sky_nibble(&mut sky_stage, x, ly, z, 15);
                    }
                    status |= 2;
                }
            }

            // 2. Cells at and below `top_y` until light reaches 0
            if zt_stage[col] == i32::MIN {
                let start_ly = i64::from(local_hi).min(local_top);
                if start_ly >= i64::from(local_lo) {
                    let mut nl = nl_stage[col];
                    let mut nd = nd_stage[col];
                    let xz_base = (x << 8) | (z << 4);

                    for ly_i in (local_lo..=start_ly as i32).rev() {
                        nl -= nd;
                        let light = if nl < 0 { 0 } else { nl };
                        if light == 0 {
                            zt_stage[col] = sec_bottom + ly_i;
                            status |= 4;
                            break;
                        }
                        let ly = ly_i as usize;
                        if is_empty_section != 0 {
                            if light != 15 {
                                write_sky_nibble(&mut sky_stage, x, ly, z, light as u8);
                                status |= 1;
                            }
                        } else {
                            write_sky_nibble(&mut sky_stage, x, ly, z, light as u8);
                            status |= 2;
                        }

                        let atten = match words_opt {
                            None => {
                                if is_empty_section != 0 {
                                    pal_atten[0]
                                } else {
                                    pal_atten[singleton_idx as usize]
                                }
                            }
                            Some(sw) => {
                                let cell = xz_base | ly;
                                let local = if is_pow2 {
                                    let bit_idx = cell << bits_log2;
                                    ((sw[bit_idx >> 5] >> (bit_idx & 31)) & mask) as usize
                                } else {
                                    let w_idx = match bits_u {
                                        3 => cell / 10,
                                        5 => cell / 6,
                                        6 => cell / 5,
                                        _ => cell / epw,
                                    };
                                    let slot = match bits_u {
                                        3 => cell - w_idx * 10,
                                        5 => cell - w_idx * 6,
                                        6 => cell - w_idx * 5,
                                        _ => cell % epw,
                                    };
                                    ((sw[w_idx] >> ((slot as u32) * bits_u)) & mask) as usize
                                };
                                if !full_pal && local >= plen {
                                    return -3;
                                }
                                pal_atten[local]
                            }
                        };

                        if atten == 255 {
                            nl = 0;
                        } else {
                            nd = nd.saturating_add(atten as i32);
                        }
                    }

                    nl_stage[col] = nl;
                    nd_stage[col] = nd;
                }
            }
        }
    }

    next_light_io.copy_from_slice(&nl_stage);
    next_decrease_io.copy_from_slice(&nd_stage);
    zero_top_io.copy_from_slice(&zt_stage);
    sky_io_slice.copy_from_slice(&sky_stage);
    status
}
}

ffi_export! { -1;
/// Top-down section heightmap scanner for `LevelDBChunk.recalculateHeightMap()`.
///
/// Resolves only columns whose bit `(z << 4) | x` is still set (`1`) in `unresolved_io[0..4]`.
/// Because Bedrock section storage indexes cells as `(x << 8) | (z << 4) | ly` (`ly = 0..15` contiguous),
/// `Pow2` widths `1, 2, 4, 8` read each unresolved column from 0.5..4 contiguous `u32` words.
///
/// Stages all updates on stack so any corrupt palette index (`-3`) leaves `unresolved_io` and
/// `heights_out` completely untouched.
///
/// Returns remaining unresolved column count (`0..=256`) on success, `-1` on invalid arguments,
/// or `-3` on corrupt palette index.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_scan_heightmap_section(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    singleton_idx: i32,
    pal_non_air_ptr: *const u8,
    pal_len: i32,
    sec_base_y: i32,
    lo_y: i32,
    hi_y: i32,
    unresolved_io_ptr: *mut u64,
    heights_out_ptr: *mut i32,
) -> i32 {
    if pal_non_air_ptr.is_null()
        || unresolved_io_ptr.is_null()
        || heights_out_ptr.is_null()
        || pal_len <= 0
        || pal_len > (SECTION_SIZE as i32)
        || lo_y < 0
        || hi_y > 15
        || lo_y > hi_y
        || sec_base_y < -1_048_576
        || sec_base_y > 1_048_576
    {
        return -1;
    }
    let plen = pal_len as usize;
    let pal_non_air = unsafe { std::slice::from_raw_parts(pal_non_air_ptr, plen) };
    let unresolved_io = unsafe { std::slice::from_raw_parts_mut(unresolved_io_ptr, 4) };
    let heights_out = unsafe { std::slice::from_raw_parts_mut(heights_out_ptr, 256) };

    let mut u_stage = [0u64; 4];
    u_stage.copy_from_slice(unresolved_io);
    if (u_stage[0] | u_stage[1] | u_stage[2] | u_stage[3]) == 0 {
        return 0;
    }

    if src_bits == 0 {
        if singleton_idx < 0 || (singleton_idx as usize) >= plen {
            return -3;
        }
        if pal_non_air[singleton_idx as usize] != 0 {
            let val = sec_base_y.wrapping_add(hi_y).wrapping_add(1);
            for q in 0..4usize {
                let mut m = u_stage[q];
                while m != 0 {
                    let b = m.trailing_zeros() as usize;
                    heights_out[(q << 6) | b] = val;
                    m &= m - 1;
                }
                unresolved_io[q] = 0;
            }
            return 0;
        }
        return (u_stage[0].count_ones()
            + u_stage[1].count_ones()
            + u_stage[2].count_ones()
            + u_stage[3].count_ones()) as i32;
    }

    if src_words_ptr.is_null() {
        return -1;
    }
    let Some((bits_u, epw, needed_words)) = valid_section_width(src_bits) else {
        return -1;
    };
    if src_words_len < (needed_words as i32) {
        return -1;
    }
    let sw = unsafe { std::slice::from_raw_parts(src_words_ptr, needed_words) };
    let full_pal = bits_u < 32 && plen >= (1usize << bits_u);
    let mask = ((1u64 << bits_u) - 1) as u32;
    let lo_u = lo_y as usize;
    let hi_u = hi_y as usize;

    let mut h_stage = [0i32; 256];
    h_stage.copy_from_slice(heights_out);

    let y_range_mask16: u16 = (((2u32 << (hi_u as u32)) - (1u32 << (lo_u as u32))) & 0xFFFF) as u16;
    let fast_1bit_air0 = bits_u == 1 && plen >= 2 && pal_non_air[0] == 0 && pal_non_air[1] != 0;

    for q in 0..4usize {
        let mut m = u_stage[q];
        while m != 0 {
            let b = m.trailing_zeros() as usize;
            let col = (q << 6) | b;
            let x = col & 15;
            let z = col >> 4;
            let xz_base = (x << 8) | (z << 4);

            if fast_1bit_air0 {
                let col16 = (((sw[xz_base >> 5] >> (xz_base & 16)) & 0xFFFF) as u16) & y_range_mask16;
                if col16 != 0 {
                    let ly = 15 - (col16.leading_zeros() as i32);
                    h_stage[col] = sec_base_y.wrapping_add(ly).wrapping_add(1);
                    u_stage[q] &= !(1u64 << b);
                }
            } else if bits_u == 2 {
                let col_w = sw[xz_base >> 4];
                for ly in (lo_u..=hi_u).rev() {
                    let local = ((col_w >> (ly << 1)) & 3) as usize;
                    if !full_pal && local >= plen {
                        return -3;
                    }
                    if pal_non_air[local] != 0 {
                        h_stage[col] = sec_base_y.wrapping_add(ly as i32).wrapping_add(1);
                        u_stage[q] &= !(1u64 << b);
                        break;
                    }
                }
            } else if bits_u == 4 {
                let w_base = xz_base >> 3;
                let col_u64 = ((sw[w_base + 1] as u64) << 32) | (sw[w_base] as u64);
                for ly in (lo_u..=hi_u).rev() {
                    let local = ((col_u64 >> (ly << 2)) & 0xF) as usize;
                    if !full_pal && local >= plen {
                        return -3;
                    }
                    if pal_non_air[local] != 0 {
                        h_stage[col] = sec_base_y.wrapping_add(ly as i32).wrapping_add(1);
                        u_stage[q] &= !(1u64 << b);
                        break;
                    }
                }
            } else if bits_u == 8 {
                let w_base = xz_base >> 2;
                for ly in (lo_u..=hi_u).rev() {
                    let local = ((sw[w_base + (ly >> 2)] >> ((ly & 3) << 3)) & 0xFF) as usize;
                    if !full_pal && local >= plen {
                        return -3;
                    }
                    if pal_non_air[local] != 0 {
                        h_stage[col] = sec_base_y.wrapping_add(ly as i32).wrapping_add(1);
                        u_stage[q] &= !(1u64 << b);
                        break;
                    }
                }
            } else if bits_u.is_power_of_two() {
                let bits_log2 = bits_u.trailing_zeros();
                for ly in (lo_u..=hi_u).rev() {
                    let cell = xz_base | ly;
                    let bit_idx = cell << bits_log2;
                    let local = ((sw[bit_idx >> 5] >> (bit_idx & 31)) & mask) as usize;
                    if !full_pal && local >= plen {
                        return -3;
                    }
                    if pal_non_air[local] != 0 {
                        h_stage[col] = sec_base_y.wrapping_add(ly as i32).wrapping_add(1);
                        u_stage[q] &= !(1u64 << b);
                        break;
                    }
                }
            } else {
                for ly in (lo_u..=hi_u).rev() {
                    let cell = xz_base | ly;
                    let w_idx = match bits_u {
                        3 => cell / 10,
                        5 => cell / 6,
                        6 => cell / 5,
                        _ => cell / epw,
                    };
                    let slot = match bits_u {
                        3 => cell - w_idx * 10,
                        5 => cell - w_idx * 6,
                        6 => cell - w_idx * 5,
                        _ => cell % epw,
                    };
                    let local = ((sw[w_idx] >> ((slot as u32) * bits_u)) & mask) as usize;
                    if !full_pal && local >= plen {
                        return -3;
                    }
                    if pal_non_air[local] != 0 {
                        h_stage[col] = sec_base_y.wrapping_add(ly as i32).wrapping_add(1);
                        u_stage[q] &= !(1u64 << b);
                        break;
                    }
                }
            }

            m &= m - 1;
        }
    }

    unresolved_io.copy_from_slice(&u_stage);
    heights_out.copy_from_slice(&h_stage);
    (u_stage[0].count_ones()
        + u_stage[1].count_ones()
        + u_stage[2].count_ones()
        + u_stage[3].count_ones()) as i32
}
}

// Cap at 63 sections (1,008 blocks) so `modified_section_mask` bits 0..=62 never touch the i64 sign bit;
// ring buffer stays 64 * 4096 = 262,144 (power of two) for O(1) bitmask wrapping.
const MAX_LIGHT_SECTIONS: usize = 63;
const MAX_LIGHT_CELLS: usize = 64 * SECTION_SIZE; // 262,144 (power of two)
const LIGHT_QUEUE_MASK: usize = MAX_LIGHT_CELLS - 1;

const SEC_FLAG_EMPTY: i32 = 1 << 0;
const SEC_FLAG_NEEDS_SEED: i32 = 1 << 1;
const SEC_FLAG_HAS_EXISTING_BL: i32 = 1 << 2;

struct BlockLightScratch {
    steps: Vec<u8>,
    in_queue: Vec<u64>,
    queue: Vec<u32>,
}

impl BlockLightScratch {
    const fn new() -> Self {
        Self {
            steps: Vec::new(),
            in_queue: Vec::new(),
            queue: Vec::new(),
        }
    }

    fn ensure_capacity(&mut self, sec_count: usize) -> bool {
        let cells = sec_count * SECTION_SIZE;
        if self.steps.len() < cells {
            if self.steps.try_reserve(cells - self.steps.len()).is_err() {
                return false;
            }
            self.steps.resize(cells, 1);
        }
        let qwords = cells >> 6;
        if self.in_queue.len() < qwords {
            if self.in_queue.try_reserve(qwords - self.in_queue.len()).is_err() {
                return false;
            }
            self.in_queue.resize(qwords, 0);
        }
        // Always clear all active qwords (even on growth) so aborted calls never leave stale bits.
        self.in_queue[..qwords].fill(0);
        if self.queue.len() < MAX_LIGHT_CELLS {
            if self.queue.try_reserve_exact(MAX_LIGHT_CELLS - self.queue.len()).is_err() {
                return false;
            }
            self.queue.resize(MAX_LIGHT_CELLS, 0);
        }
        true
    }
}

thread_local! {
    static BL_SCRATCH: std::cell::RefCell<BlockLightScratch> =
        const { std::cell::RefCell::new(BlockLightScratch::new()) };
}

#[inline(always)]
fn read_bl_nibble(bl_io: &[u8], sec: usize, x: usize, ly: usize, z: usize) -> u8 {
    let idx = (sec << 11) | (ly << 7) | (z << 3) | (x >> 1);
    let shift = (x & 1) << 2;
    (bl_io[idx] >> shift) & 0x0F
}

#[inline(always)]
fn write_bl_nibble(bl_io: &mut [u8], sec: usize, x: usize, ly: usize, z: usize, val: u8) {
    let idx = (sec << 11) | (ly << 7) | (z << 3) | (x >> 1);
    let shift = (x & 1) << 2;
    bl_io[idx] = (bl_io[idx] & !(0x0Fu8 << shift)) | ((val & 0x0F) << shift);
}

#[inline]
fn unpack_section_steps_and_seed(
    sec: usize,
    meta: &[i32],
    all_words: &[u32],
    all_pal: &[u8],
    air_step: u8,
    do_seed: bool,
    steps_out: &mut [u8],
    bl_io: &mut [u8],
    bl_ready_mask: &mut u64,
    modified_mask: &mut u64,
    in_queue: &mut [u64],
    queue: &mut [u32],
    q_tail: &mut usize,
) -> Result<(), i32> {
    let base = sec * 7;
    let flags = meta[base];
    let ly_lo = ((flags >> 8) & 0x0F) as usize;
    let ly_hi = ((flags >> 12) & 0x0F) as usize;
    if ly_lo > ly_hi || ly_hi > 15 {
        return Err(-1);
    }
    let is_empty = (flags & SEC_FLAG_EMPTY) != 0;
    let has_existing_bl = (flags & SEC_FLAG_HAS_EXISTING_BL) != 0;
    let sec_bit = 1u64 << sec;
    if (*bl_ready_mask & sec_bit) == 0 {
        if !has_existing_bl {
            bl_io[(sec << 11)..((sec + 1) << 11)].fill(0);
        }
        *bl_ready_mask |= sec_bit;
    }

    let steps_slice = &mut steps_out[(sec << 12)..((sec + 1) << 12)];
    if is_empty {
        steps_slice.fill(air_step);
        if do_seed && has_existing_bl {
            for x in 0..16usize {
                for z in 0..16usize {
                    for ly in ly_lo..=ly_hi {
                        let cur = read_bl_nibble(bl_io, sec, x, ly, z);
                        if cur > 1 {
                            let node = (sec << 12) | (ly << 8) | (z << 4) | x;
                            let qw = node >> 6;
                            let qb = 1u64 << (node & 63);
                            if (in_queue[qw] & qb) == 0 {
                                in_queue[qw] |= qb;
                                queue[*q_tail & LIGHT_QUEUE_MASK] = node as u32;
                                *q_tail = q_tail.wrapping_add(1);
                            }
                        }
                    }
                }
            }
        }
        return Ok(());
    }

    let words_off = meta[base + 1];
    let words_len = meta[base + 2];
    let src_bits = meta[base + 3];
    let singleton_idx = meta[base + 4];
    let pal_off = meta[base + 5];
    let pal_len = meta[base + 6];
    if pal_off < 0 || pal_len <= 0 {
        return Err(-1);
    }
    let p_start = pal_off as usize;
    let p_end = p_start.checked_add(pal_len as usize).ok_or(-1)?;
    if p_end > all_pal.len() {
        return Err(-1);
    }
    let pal = &all_pal[p_start..p_end];
    let plen = pal.len();

    if src_bits == 0 {
        if singleton_idx < 0 || (singleton_idx as usize) >= plen {
            return Err(-3);
        }
        let packed = pal[singleton_idx as usize];
        let emitted = packed & 0x0F;
        let step = (packed >> 4).max(1);
        steps_slice.fill(step);
        if do_seed && (emitted > 0 || has_existing_bl) {
            for x in 0..16usize {
                for z in 0..16usize {
                    for ly in ly_lo..=ly_hi {
                        let cur = if emitted > 0 {
                            write_bl_nibble(bl_io, sec, x, ly, z, emitted);
                            *modified_mask |= sec_bit;
                            emitted
                        } else {
                            read_bl_nibble(bl_io, sec, x, ly, z)
                        };
                        if cur > 1 {
                            let node = (sec << 12) | (ly << 8) | (z << 4) | x;
                            let qw = node >> 6;
                            let qb = 1u64 << (node & 63);
                            if (in_queue[qw] & qb) == 0 {
                                in_queue[qw] |= qb;
                                queue[*q_tail & LIGHT_QUEUE_MASK] = node as u32;
                                *q_tail = q_tail.wrapping_add(1);
                            }
                        }
                    }
                }
            }
        }
        return Ok(());
    }

    let Some((bits_u, epw, needed_words)) = valid_section_width(src_bits) else {
        return Err(-1);
    };
    if words_off < 0 || words_len < (needed_words as i32) {
        return Err(-1);
    }
    let w_start = words_off as usize;
    let w_end = w_start.checked_add(needed_words).ok_or(-1)?;
    if w_end > all_words.len() {
        return Err(-1);
    }
    let sw = &all_words[w_start..w_end];
    let mask = ((1u64 << bits_u) - 1) as u32;
    let full_pal = bits_u < 32 && plen >= (1usize << bits_u);
    let full_y = ly_lo == 0 && ly_hi == 15;
    let zero_packed = pal[0];
    let zero_step = (zero_packed >> 4).max(1);
    let can_fast_zero_word = !do_seed || (!has_existing_bl && (zero_packed & 0x0F) == 0);

    let mut cell = 0usize;
    for &raw_w in sw {
        let limit = SECTION_SIZE.min(cell + epw);
        if can_fast_zero_word && raw_w == 0 {
            steps_slice[cell..limit].fill(zero_step);
            cell = limit;
            continue;
        }
        let mut word = raw_w;
        while cell < limit {
            let local = (word & mask) as usize;
            word >>= bits_u;
            if !full_pal && local >= plen {
                return Err(-3);
            }
            let packed = pal[local];
            steps_slice[cell] = (packed >> 4).max(1);
            if do_seed {
                let ly = cell & 15;
                if full_y || (ly >= ly_lo && ly <= ly_hi) {
                    let emitted = packed & 0x0F;
                    if emitted > 0 || has_existing_bl {
                        let x = cell >> 8;
                        let z = (cell >> 4) & 15;
                        let cur = if emitted > 0 {
                            write_bl_nibble(bl_io, sec, x, ly, z, emitted);
                            *modified_mask |= sec_bit;
                            emitted
                        } else {
                            read_bl_nibble(bl_io, sec, x, ly, z)
                        };
                        if cur > 1 {
                            let node = (sec << 12) | (ly << 8) | (z << 4) | x;
                            let qw = node >> 6;
                            let qb = 1u64 << (node & 63);
                            if (in_queue[qw] & qb) == 0 {
                                in_queue[qw] |= qb;
                                queue[*q_tail & LIGHT_QUEUE_MASK] = node as u32;
                                *q_tail = q_tail.wrapping_add(1);
                            }
                        }
                    }
                }
            }
            cell += 1;
        }
    }
    Ok(())
}

ffi_export! { -1;
/// Whole-chunk block-light seeding + 6-neighbor 3D flood-fill BFS for isolated
/// `LevelDBChunk.cloneForLightPopulation()` snapshots.
///
/// Unpacks section attenuation tables lazily: dark sections untouched by any light wave
/// incur zero word unpacking and zero `bl_io` clearing.
///
/// Returns `modified_section_mask >= 0` (`bit s == 1` iff section `s` had block light modified),
/// or negative error code (`-1` invalid args, `-2` scratch unavailable, `-3` corrupt palette index)
/// before any Java section is mutated.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_populate_blocklight(
    sec_count: i32,
    sec_meta_ptr: *const i32,
    all_words_ptr: *const u32,
    all_words_len: i32,
    all_pal_ptr: *const u8,
    all_pal_len: i32,
    air_filter: i32,
    bl_io_ptr: *mut u8,
    bl_io_len: i32,
) -> i64 {
    if sec_count <= 0
        || (sec_count as usize) > MAX_LIGHT_SECTIONS
        || sec_meta_ptr.is_null()
        || bl_io_ptr.is_null()
        || all_words_len < 0
        || all_pal_len < 0
        || (all_words_len > 0 && all_words_ptr.is_null())
        || (all_pal_len > 0 && all_pal_ptr.is_null())
    {
        return -1;
    }
    let sc = sec_count as usize;
    let needed_bl = sc * 2048;
    if (bl_io_len as usize) < needed_bl || bl_io_len < 0 {
        return -1;
    }
    let meta = unsafe { std::slice::from_raw_parts(sec_meta_ptr, sc * 7) };
    let all_words = if all_words_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(all_words_ptr, all_words_len as usize) }
    };
    let all_pal = if all_pal_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(all_pal_ptr, all_pal_len as usize) }
    };
    let bl_io = unsafe { std::slice::from_raw_parts_mut(bl_io_ptr, needed_bl) };
    let air_step = air_filter.clamp(1, 15) as u8;

    // Fast pre-check: if NO section needs seeding (`SEC_FLAG_NEEDS_SEED`), return 0 immediately!
    let mut any_seed = false;
    for s in 0..sc {
        if (meta[s * 7] & SEC_FLAG_NEEDS_SEED) != 0 {
            any_seed = true;
            break;
        }
    }
    if !any_seed {
        return 0;
    }

    let run = |scratch: &mut BlockLightScratch, bl_io: &mut [u8]| -> i64 {
        if !scratch.ensure_capacity(sc) {
            return -2;
        }
        let BlockLightScratch {
            steps,
            in_queue,
            queue,
        } = scratch;

        let mut unpacked_mask = 0u64;
        let mut bl_ready_mask = 0u64;
        let mut modified_mask = 0u64;
        let mut q_head = 0usize;
        let mut q_tail = 0usize;

        for s in 0..sc {
            let flags = meta[s * 7];
            if (flags & SEC_FLAG_HAS_EXISTING_BL) != 0 {
                bl_ready_mask |= 1u64 << s;
            }
            if (flags & SEC_FLAG_NEEDS_SEED) != 0 {
                if let Err(code) = unpack_section_steps_and_seed(
                    s,
                    meta,
                    all_words,
                    all_pal,
                    air_step,
                    true,
                    steps,
                    bl_io,
                    &mut bl_ready_mask,
                    &mut modified_mask,
                    in_queue,
                    queue,
                    &mut q_tail,
                ) {
                    return code as i64;
                }
                unpacked_mask |= 1u64 << s;
            }
        }

        const DIRS: [(i32, i32, i32); 6] = [
            (-1, 0, 0),
            (1, 0, 0),
            (0, -1, 0),
            (0, 1, 0),
            (0, 0, -1),
            (0, 0, 1),
        ];

        while q_head != q_tail {
            let node = queue[q_head & LIGHT_QUEUE_MASK] as usize;
            q_head = q_head.wrapping_add(1);
            in_queue[node >> 6] &= !(1u64 << (node & 63));

            let x = node & 15;
            let z = (node >> 4) & 15;
            let ly = (node >> 8) & 15;
            let s = node >> 12;
            let light = read_bl_nibble(bl_io, s, x, ly, z);
            if light <= 1 {
                continue;
            }

            for &(dx, dy, dz) in &DIRS {
                let nx_i = (x as i32) + dx;
                let nz_i = (z as i32) + dz;
                if (nx_i | nz_i) & !15 != 0 {
                    continue;
                }
                let mut ns_i = s as i32;
                let mut nly_i = (ly as i32) + dy;
                if nly_i < 0 {
                    ns_i -= 1;
                    nly_i = 15;
                } else if nly_i > 15 {
                    ns_i += 1;
                    nly_i = 0;
                }
                if ns_i < 0 || (ns_i as usize) >= sc {
                    continue;
                }
                let ns = ns_i as usize;
                let nflags = meta[ns * 7];
                let n_lo = (nflags >> 8) & 0x0F;
                let n_hi = (nflags >> 12) & 0x0F;
                if nly_i < n_lo || nly_i > n_hi {
                    continue;
                }

                let ns_bit = 1u64 << ns;
                if (unpacked_mask & ns_bit) == 0 {
                    if let Err(code) = unpack_section_steps_and_seed(
                        ns,
                        meta,
                        all_words,
                        all_pal,
                        air_step,
                        false,
                        steps,
                        bl_io,
                        &mut bl_ready_mask,
                        &mut modified_mask,
                        in_queue,
                        queue,
                        &mut q_tail,
                    ) {
                        return code as i64;
                    }
                    unpacked_mask |= ns_bit;
                }

                let nx = nx_i as usize;
                let nz = nz_i as usize;
                let nly = nly_i as usize;
                let step = steps[(ns << 12) | (nx << 8) | (nz << 4) | nly];
                let cand = (light as i32) - (step as i32);
                if cand > 0 {
                    let cur = read_bl_nibble(bl_io, ns, nx, nly, nz) as i32;
                    if cand > cur {
                        write_bl_nibble(bl_io, ns, nx, nly, nz, cand as u8);
                        modified_mask |= ns_bit;
                        if cand > 1 {
                            let nnode = (ns << 12) | (nly << 8) | (nz << 4) | nx;
                            let qw = nnode >> 6;
                            let qb = 1u64 << (nnode & 63);
                            if (in_queue[qw] & qb) == 0 {
                                in_queue[qw] |= qb;
                                queue[q_tail & LIGHT_QUEUE_MASK] = nnode as u32;
                                q_tail = q_tail.wrapping_add(1);
                            }
                        }
                    }
                }
            }
        }

        modified_mask as i64
    };

    let mut bl_opt = Some(bl_io);
    match BL_SCRATCH.try_with(|cell| {
        let b = bl_opt.take().unwrap();
        match cell.try_borrow_mut() {
            Ok(mut guard) => run(&mut guard, b),
            Err(_) => {
                let mut fallback = BlockLightScratch::new();
                run(&mut fallback, b)
            }
        }
    }) {
        Ok(res) => res,
        Err(_) => {
            let mut fallback = BlockLightScratch::new();
            run(&mut fallback, bl_opt.take().unwrap())
        }
    }
}
}

ffi_export! { -1;
/// Packs 256 2D `(x << 4) | z` biome column bytes (`0..=255` unsigned) into a 4,096-cell 3D
/// `PalettedBlockStorage` (`V0, V1, V2, V3, V4, V5, V6, V8`) in a single pass with SWAR column
/// broadcast, preserving exact first-seen palette order and `version = 16 * diff_cols`.
///
/// Writes `out_meta3 = [bits, pal_len, version]` and returns `word_count` (`0..=1024`), or `< 0` on error.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_pack_biome_columns_2d(
    cols256_ptr: *const u8,
    dst_words_ptr: *mut u32,
    dst_words_cap: i32,
    dst_pal_ptr: *mut i32,
    dst_pal_cap: i32,
    out_meta3_ptr: *mut i32,
) -> i32 {
    if cols256_ptr.is_null()
        || dst_pal_ptr.is_null()
        || out_meta3_ptr.is_null()
        || dst_pal_cap < 256
        || dst_words_cap < 0
    {
        return -1;
    }
    let cols = unsafe { std::slice::from_raw_parts(cols256_ptr, 256) };
    let dst_pal = unsafe { std::slice::from_raw_parts_mut(dst_pal_ptr, 256) };
    let out_meta = unsafe { std::slice::from_raw_parts_mut(out_meta3_ptr, 3) };

    let first = cols[0];
    let mut lut = [0xFFFFu16; 256];
    let mut col_slot = [0u8; 256];
    lut[first as usize] = 0;
    dst_pal[0] = first as i32;
    let mut pal_len = 1usize;
    let mut diff_cols = 0i32;

    for col in 1..256usize {
        let b = cols[col];
        if b != first {
            diff_cols += 1;
            let idx = b as usize;
            let mut slot = lut[idx];
            if slot == 0xFFFF {
                slot = pal_len as u16;
                lut[idx] = slot;
                dst_pal[pal_len] = b as i32;
                pal_len += 1;
            }
            col_slot[col] = slot as u8;
        }
    }

    if pal_len == 1 {
        out_meta[0] = 0;
        out_meta[1] = 1;
        out_meta[2] = 0;
        return 0;
    }

    let (bits, epw, word_count): (i32, usize, usize) = match pal_len {
        2 => (1, 32, 128),
        3..=4 => (2, 16, 256),
        5..=8 => (3, 10, 410),
        9..=16 => (4, 8, 512),
        17..=32 => (5, 6, 683),
        33..=64 => (6, 5, 820),
        _ => (8, 4, 1024),
    };
    if dst_words_ptr.is_null() || (dst_words_cap as usize) < word_count {
        return -2;
    }
    let dst_words = unsafe { std::slice::from_raw_parts_mut(dst_words_ptr, word_count) };

    match bits {
        1 => {
            for w in 0..128usize {
                let c0 = (col_slot[w * 2] as u32).wrapping_mul(0xFFFF);
                let c1 = (col_slot[w * 2 + 1] as u32).wrapping_mul(0xFFFF);
                dst_words[w] = c0 | (c1 << 16);
            }
        }
        2 => {
            for col in 0..256usize {
                dst_words[col] = (col_slot[col] as u32).wrapping_mul(0x5555_5555);
            }
        }
        4 => {
            for col in 0..256usize {
                let rep = (col_slot[col] as u32).wrapping_mul(0x1111_1111);
                let base = col * 2;
                dst_words[base] = rep;
                dst_words[base + 1] = rep;
            }
        }
        8 => {
            for col in 0..256usize {
                let rep = (col_slot[col] as u32).wrapping_mul(0x0101_0101);
                let base = col * 4;
                dst_words[base] = rep;
                dst_words[base + 1] = rep;
                dst_words[base + 2] = rep;
                dst_words[base + 3] = rep;
            }
        }
        _ => {
            // Padded widths V3 (10/word), V5 (6/word), V6 (5/word): 16-entry SWAR column packer
            // (all three fill 30 bits/word `0x3FFF_FFFF`, eliminating the 16x inner Y loop!).
            let bits_u = bits as u32;
            let mult: u32 = match bits {
                3 => 0x0924_9249,
                5 => 0x0210_8421,
                _ => 0x0104_1041,
            };
            let mut w_idx = 0usize;
            let mut entries_in_acc = 0usize;
            let mut shift = 0u32;
            let mut acc = 0u32;
            for &s in &col_slot {
                let rep = (s as u32).wrapping_mul(mult);
                let need = epw - entries_in_acc;
                dst_words[w_idx] = acc | ((rep << shift) & 0x3FFF_FFFF);
                w_idx += 1;
                let mut left = 16 - need;
                while left >= epw {
                    dst_words[w_idx] = rep;
                    w_idx += 1;
                    left -= epw;
                }
                entries_in_acc = left;
                shift = (left as u32) * bits_u;
                acc = if shift == 0 { 0 } else { rep & ((1u32 << shift) - 1) };
            }
            if entries_in_acc > 0 {
                dst_words[w_idx] = acc;
            }
        }
    }

    out_meta[0] = bits;
    out_meta[1] = pal_len as i32;
    out_meta[2] = diff_cols * 16;
    word_count as i32
}
}

ffi_export! { -1;
/// Serializes a `PalettedBlockStorage` section (`V0..V16`) directly into a contiguous byte buffer:
/// `[header_byte]` + (if `words_len > 0`: `[LE32 words...][ZigZag VarInt pal_len]`) + `[ZigZag VarInt pal[0..pal_len]]`.
///
/// Note: `words_len == 0` encodes `BitArrayVersion.V0` (no word array and no palette length prefix).
/// Returns total bytes written (`>= 1`), `-1` on invalid arguments, or `-2` if `dst_cap` is insufficient.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_paletted_section(
    header_byte: i32,
    words_ptr: *const u32,
    words_len: i32,
    pal_ptr: *const i32,
    pal_len: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
) -> i32 {
    if dst_ptr.is_null()
        || dst_cap <= 0
        || words_len < 0
        || pal_len < 0
        || (words_len > 0 && words_ptr.is_null())
        || (pal_len > 0 && pal_ptr.is_null())
    {
        return -1;
    }
    let w_len = words_len as usize;
    let p_len = pal_len as usize;
    let Some(word_bytes) = w_len.checked_mul(4) else {
        return -1;
    };
    let Some(min_bytes) = 1usize.checked_add(word_bytes) else {
        return -1;
    };
    if (dst_cap as usize) < min_bytes {
        return -2;
    }

    let out = unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) };
    out[0] = header_byte as u8;
    let mut pos = 1usize;

    if w_len > 0 {
        #[cfg(target_endian = "little")]
        unsafe {
            std::ptr::copy_nonoverlapping(words_ptr as *const u8, out.as_mut_ptr().add(1), word_bytes);
        }
        #[cfg(target_endian = "big")]
        {
            let words = unsafe { std::slice::from_raw_parts(words_ptr, w_len) };
            for (i, &w) in words.iter().enumerate() {
                let off = 1 + i * 4;
                out[off..off + 4].copy_from_slice(&w.to_le_bytes());
            }
        }
        pos += word_bytes;
        if !put_zigzag_varint(out, &mut pos, pal_len) {
            return -2;
        }
    }

    if p_len > 0 {
        let pal = unsafe { std::slice::from_raw_parts(pal_ptr, p_len) };
        for &id in pal {
            if !put_zigzag_varint(out, &mut pos, id) {
                return -2;
            }
        }
    }
    pos as i32
}
}

// ---------- Fused LevelDB Subchunk Word Unpacker + Raw LE NBT Palette Scanner ----------

const MAX_CACHED_RAW_PALETTE_BYTES: usize = 512;
const NBT_MAX_DEPTH: usize = 16;

const PALETTE_HASH_SEED: u64 = 0x9E37_79B9_7F4A_7C15;
const PALETTE_PRIME: u64 = 0xC2B2_AE35_D247_B573;
const BLOCK_PRIME: u64 = 0x9E37_79B1_85EB_CA87;

#[inline(always)]
fn mix_palette_word(h: u64, word: u64) -> u64 {
    let mut k = word.wrapping_mul(PALETTE_PRIME);
    k = k.rotate_left(31);
    k = k.wrapping_mul(BLOCK_PRIME);
    let h2 = h ^ k;
    h2.rotate_left(27).wrapping_mul(5).wrapping_add(0x52DC_E729)
}

/// Bit-exact port of `StateBlockStorage.hashRawPaletteSlice` so Java's `PALETTE_DECODE_CACHE`
/// receives identical hashes whether scanned in Java or Rust.
#[inline]
pub fn hash_raw_palette_slice(bytes: &[u8]) -> i32 {
    let len = bytes.len();
    let mut h = PALETTE_HASH_SEED ^ ((len as i32 as i64 as u64).wrapping_mul(BLOCK_PRIME));
    let mut idx = 0usize;
    let mut rem = len;
    while rem >= 8 {
        let mut b = [0u8; 8];
        b.copy_from_slice(&bytes[idx..idx + 8]);
        h = mix_palette_word(h, u64::from_le_bytes(b));
        idx += 8;
        rem -= 8;
    }
    if rem >= 4 {
        let mut b = [0u8; 4];
        b.copy_from_slice(&bytes[idx..idx + 4]);
        h = mix_palette_word(h, u32::from_le_bytes(b) as u64);
        idx += 4;
        rem -= 4;
    }
    if rem >= 2 {
        let mut b = [0u8; 2];
        b.copy_from_slice(&bytes[idx..idx + 2]);
        h = mix_palette_word(h, u16::from_le_bytes(b) as u64);
        idx += 2;
        rem -= 2;
    }
    if rem == 1 {
        h = mix_palette_word(h, bytes[idx] as u64);
    }
    h ^= h >> 33;
    h = h.wrapping_mul(0xff51_afd7_ed55_8ccd);
    h ^= h >> 33;
    h = h.wrapping_mul(0xc4ce_b9fe_1a85_ec53);
    h ^= h >> 33;
    ((h ^ (h >> 32)) as u32) as i32
}

#[inline(always)]
fn fixed_nbt_tag_width(tag_type: u8) -> usize {
    match tag_type {
        1 => 1,
        2 => 2,
        3 | 5 => 4,
        4 | 6 => 8,
        _ => 0,
    }
}

fn skip_nbt_payload_le(buf: &[u8], mut cursor: usize, limit: usize, tag_type: u8, depth: isize) -> Option<usize> {
    match tag_type {
        1 => (limit - cursor >= 1).then_some(cursor + 1),
        2 => (limit - cursor >= 2).then_some(cursor + 2),
        3 | 5 => (limit - cursor >= 4).then_some(cursor + 4),
        4 | 6 => (limit - cursor >= 8).then_some(cursor + 8),
        7 => {
            if limit - cursor < 4 {
                return None;
            }
            let len = i32::from_le_bytes([buf[cursor], buf[cursor + 1], buf[cursor + 2], buf[cursor + 3]]);
            cursor += 4;
            if len < 0 || (len as usize) > limit - cursor {
                return None;
            }
            Some(cursor + len as usize)
        }
        8 => {
            if limit - cursor < 2 {
                return None;
            }
            let len = u16::from_le_bytes([buf[cursor], buf[cursor + 1]]) as usize;
            cursor += 2;
            (limit - cursor >= len).then_some(cursor + len)
        }
        9 => {
            if depth - 1 < 0 || limit - cursor < 5 {
                return None;
            }
            let elem_type = buf[cursor];
            let count = i32::from_le_bytes([buf[cursor + 1], buf[cursor + 2], buf[cursor + 3], buf[cursor + 4]]);
            cursor += 5;
            if count < 0 || elem_type > 12 {
                return None;
            }
            let count_u = count as usize;
            if count_u == 0 {
                return Some(cursor);
            }
            if elem_type == 0 {
                return None;
            }
            let fixed = fixed_nbt_tag_width(elem_type);
            if fixed > 0 {
                let bytes = count_u.checked_mul(fixed)?;
                return (limit - cursor >= bytes).then_some(cursor + bytes);
            }
            for _ in 0..count_u {
                cursor = skip_nbt_payload_le(buf, cursor, limit, elem_type, depth - 1)?;
            }
            Some(cursor)
        }
        10 => scan_nbt_compound_le(buf, cursor, limit, depth - 1),
        11 => {
            if limit - cursor < 4 {
                return None;
            }
            let len = i32::from_le_bytes([buf[cursor], buf[cursor + 1], buf[cursor + 2], buf[cursor + 3]]);
            cursor += 4;
            if len < 0 || (len as usize) > ((limit - cursor) >> 2) {
                return None;
            }
            Some(cursor + ((len as usize) << 2))
        }
        12 => {
            if limit - cursor < 4 {
                return None;
            }
            let len = i32::from_le_bytes([buf[cursor], buf[cursor + 1], buf[cursor + 2], buf[cursor + 3]]);
            cursor += 4;
            if len < 0 || (len as usize) > ((limit - cursor) >> 3) {
                return None;
            }
            Some(cursor + ((len as usize) << 3))
        }
        _ => None,
    }
}

fn scan_nbt_compound_le(buf: &[u8], mut cursor: usize, limit: usize, depth: isize) -> Option<usize> {
    if depth < 0 {
        return None;
    }
    while cursor < limit {
        let tag_type = buf[cursor];
        cursor += 1;
        if tag_type == 0 {
            return Some(cursor);
        }
        if tag_type > 12 || limit - cursor < 2 {
            return None;
        }
        let name_len = u16::from_le_bytes([buf[cursor], buf[cursor + 1]]) as usize;
        cursor += 2;
        if limit - cursor < name_len {
            return None;
        }
        cursor += name_len;
        cursor = skip_nbt_payload_le(buf, cursor, limit, tag_type, depth)?;
    }
    None
}

#[inline]
fn scan_palette_entry_end_le(buf: &[u8], start: usize) -> Option<usize> {
    let max_end = buf.len().min(start.saturating_add(MAX_CACHED_RAW_PALETTE_BYTES));
    if max_end.saturating_sub(start) < 4 {
        return None;
    }
    if buf[start] != 10 {
        return None;
    }
    let root_name_len = u16::from_le_bytes([buf[start + 1], buf[start + 2]]) as usize;
    let cursor = start + 3 + root_name_len;
    if cursor > max_end {
        return None;
    }
    scan_nbt_compound_le(buf, cursor, max_end, NBT_MAX_DEPTH as isize)
}

ffi_export! { -1;
/// Fused LevelDB subchunk storage unpacker + raw little-endian NBT palette boundary/hash scanner.
///
/// `src_ptr` points to the byte immediately AFTER the 1-byte `BitArrayVersion` header in a LevelDB
/// subchunk layer, with `src_len` readable bytes remaining in the buffer.
/// 1. Unpacks `expected_words` little-endian `u32` words into `dst_words_ptr`.
/// 2. Reads `palette_size` (`i32` LE) at `expected_words * 4` and writes `out_meta2_ptr[0] = palette_size`.
/// 3. Scans up to `min(palette_size, max_palette_scan)` contiguous root `TAG_Compound` entries, writing
///    `(end_rel_offset, murmur_hash32)` pairs into `out_end_hash_pairs_ptr` and setting
///    `out_meta2_ptr[1] = scanned_entries` (stopping cleanly on the first oversized/unparseable entry
///    so Java falls back to `NBTIO.read` from the exact boundary without losing already-scanned entries).
/// Returns `0` on success, `-1` on invalid arguments or truncated words+palette_size header.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_scan_leveldb_subchunk(
    src_ptr: *const u8,
    src_len: i32,
    expected_words: i32,
    dst_words_ptr: *mut u32,
    max_palette_scan: i32,
    out_end_hash_pairs_ptr: *mut i32,
    out_meta2_ptr: *mut i32,
) -> i32 {
    if src_ptr.is_null()
        || out_meta2_ptr.is_null()
        || src_len < 4
        || src_len > 262_144
        || expected_words < 0
        || expected_words > 4096
        || max_palette_scan < 0
        || max_palette_scan > 4096
    {
        return -1;
    }
    let words_u = expected_words as usize;
    if words_u > 0 && dst_words_ptr.is_null() {
        return -1;
    }
    if max_palette_scan > 0 && out_end_hash_pairs_ptr.is_null() {
        return -1;
    }
    let words_bytes = words_u * 4;
    let total_len = src_len as usize;
    if words_bytes + 4 > total_len {
        return -1;
    }

    let src = unsafe { std::slice::from_raw_parts(src_ptr, total_len) };
    if words_u > 0 {
        let dst_words = unsafe { std::slice::from_raw_parts_mut(dst_words_ptr, words_u) };
        let mut off = 0usize;
        for slot in dst_words.iter_mut() {
            let mut b = [0u8; 4];
            b.copy_from_slice(&src[off..off + 4]);
            *slot = u32::from_le_bytes(b);
            off += 4;
        }
    }

    let palette_size = i32::from_le_bytes([
        src[words_bytes],
        src[words_bytes + 1],
        src[words_bytes + 2],
        src[words_bytes + 3],
    ]);
    let out_meta2 = unsafe { std::slice::from_raw_parts_mut(out_meta2_ptr, 2) };
    out_meta2[0] = palette_size;
    out_meta2[1] = 0;

    if palette_size <= 0 || max_palette_scan == 0 {
        return 0;
    }

    let limit_entries = (palette_size as usize).min(max_palette_scan as usize);
    let out_pairs = unsafe { std::slice::from_raw_parts_mut(out_end_hash_pairs_ptr, limit_entries * 2) };
    let mut cursor = words_bytes + 4;
    let mut scanned = 0usize;
    while scanned < limit_entries {
        let Some(end) = scan_palette_entry_end_le(src, cursor) else {
            break;
        };
        let h = hash_raw_palette_slice(&src[cursor..end]);
        out_pairs[scanned * 2] = end as i32;
        out_pairs[scanned * 2 + 1] = h;
        cursor = end;
        scanned += 1;
    }
    out_meta2[1] = scanned as i32;
    0
}
}

// ---------- 64-Bit Bitmask 3D Anti-Xray & Whole-Column 3D Biome Batch Serializer (ABI v11) ----------

pub const XRAY_PAL_OPAQUE: u8 = 1 << 0;
pub const XRAY_PAL_ORE: u8 = 1 << 1;

const COL_Y_LO_MASK: u64 = 0x0001_0001_0001_0001;
const COL_Y_HI_MASK: u64 = 0x8000_8000_8000_8000;

/// Computes the 4,096-bit (`64 x u64`, indexed by `cell = (x << 8) | (z << 4) | y`, so
/// word `w = cell >> 6 = (x << 2) | (z >> 2)` and bit `b = cell & 63 = ((z & 3) << 4) | y`)
/// hidden-ore bitmask for a 16x16x16 section in ~64 bitwise `u64` operations.
///
/// A cell bit in `out_hidden64` is `1` iff:
/// 1. Its palette entry has `XRAY_PAL_ORE` (`bit 1`) set in `pal_flags`, AND
/// 2. All 6 orthogonal neighbors `(x-1, x+1, y-1, y+1, z-1, z+1)` are opaque (`XRAY_PAL_OPAQUE`).
///
/// Optional `boundary_planes96_ptr` (`96 x u16` = 6 faces x 16 strips):
/// - `[0..16]`: `-X` face (`x = -1`), strip `[z]` holds 16 Y-opacity bits
/// - `[16..32]`: `+X` face (`x = 16`), strip `[z]` holds 16 Y-opacity bits
/// - `[32..48]`: `-Z` face (`z = -1`), strip `[x]` holds 16 Y-opacity bits
/// - `[48..64]`: `+Z` face (`z = 16`), strip `[x]` holds 16 Y-opacity bits
/// - `[64..80]`: `-Y` face (`y = -1`), strip `[x]` holds 16 Z-opacity bits
/// - `[80..96]`: `+Y` face (`y = 16`), strip `[x]` holds 16 Z-opacity bits
/// When `boundary_planes96_ptr` is null, section boundary neighbors use `border_opaque_default != 0`.
///
/// Returns count of hidden ore cells (`0..=4096`), `-1` on invalid arguments, or `-3` on corrupt cell index.
#[inline]
fn compute_section_hidden_ore_mask64(
    src_words: &[u32],
    src_bits_u: u32,
    src_entries: usize,
    src_mask: u32,
    pal_flags: &[u8],
    boundary_planes: Option<&[u16; 96]>,
    border_opaque: bool,
    out_hidden: &mut [u64; 64],
) -> i32 {
    let pal_len = pal_flags.len();
    let mut opaque = [0u64; 64];
    let mut ore = [0u64; 64];
    let mut any_ore = 0u64;

    let mut cell_idx = 0usize;
    for &sw in src_words {
        let limit = SECTION_SIZE.min(cell_idx + src_entries);
        let mut word = sw;
        while cell_idx < limit {
            let local = (word & src_mask) as usize;
            word >>= src_bits_u;
            if local >= pal_len {
                return -3;
            }
            let fl = unsafe { *pal_flags.get_unchecked(local) };
            if fl != 0 {
                let w64 = cell_idx >> 6;
                let bit = 1u64 << (cell_idx & 63);
                if (fl & XRAY_PAL_OPAQUE) != 0 {
                    unsafe {
                        *opaque.get_unchecked_mut(w64) |= bit;
                    }
                }
                if (fl & XRAY_PAL_ORE) != 0 {
                    unsafe {
                        *ore.get_unchecked_mut(w64) |= bit;
                    }
                    any_ore |= bit;
                }
            }
            cell_idx += 1;
        }
    }

    if any_ore == 0 {
        out_hidden.fill(0);
        return 0;
    }

    let def_u64 = if border_opaque { u64::MAX } else { 0u64 };
    let def_u16 = if border_opaque { 0xFFFFu16 } else { 0u16 };

    #[inline(always)]
    fn pack_4cols(c0: u16, c1: u16, c2: u16, c3: u16) -> u64 {
        (c0 as u64) | ((c1 as u64) << 16) | ((c2 as u64) << 32) | ((c3 as u64) << 48)
    }

    #[inline(always)]
    fn spread_4z_to_lo(z_bits4: u16) -> u64 {
        ((z_bits4 & 1) as u64)
            | ((((z_bits4 >> 1) & 1) as u64) << 16)
            | ((((z_bits4 >> 2) & 1) as u64) << 32)
            | ((((z_bits4 >> 3) & 1) as u64) << 48)
    }

    let mut hidden_total = 0i32;
    for x in 0..16usize {
        let base = x * 4;
        let north_y16 = boundary_planes.map_or(def_u16, |bp| bp[32 + x]);
        let south_y16 = boundary_planes.map_or(def_u16, |bp| bp[48 + x]);
        let below_z16 = boundary_planes.map_or(def_u16, |bp| bp[64 + x]);
        let above_z16 = boundary_planes.map_or(def_u16, |bp| bp[80 + x]);

        for q in 0..4usize {
            let idx = base + q;
            let ore_w = ore[idx];
            if ore_w == 0 {
                out_hidden[idx] = 0;
                continue;
            }
            let cur = opaque[idx];

            let xm = if x > 0 {
                opaque[idx - 4]
            } else if let Some(bp) = boundary_planes {
                let z0 = q * 4;
                pack_4cols(bp[z0], bp[z0 + 1], bp[z0 + 2], bp[z0 + 3])
            } else {
                def_u64
            };

            let xp = if x < 15 {
                opaque[idx + 4]
            } else if let Some(bp) = boundary_planes {
                let z0 = 16 + q * 4;
                pack_4cols(bp[z0], bp[z0 + 1], bp[z0 + 2], bp[z0 + 3])
            } else {
                def_u64
            };

            let prev_col = if q > 0 {
                opaque[idx - 1] >> 48
            } else {
                north_y16 as u64
            };
            let zm = (cur << 16) | prev_col;

            let next_col = if q < 3 {
                opaque[idx + 1] & 0xFFFF
            } else {
                south_y16 as u64
            };
            let zp = (cur >> 16) | (next_col << 48);

            let bz4 = (below_z16 >> (q * 4)) & 0xF;
            let ym = ((cur << 1) & !COL_Y_LO_MASK) | spread_4z_to_lo(bz4);

            let az4 = (above_z16 >> (q * 4)) & 0xF;
            let yp = ((cur >> 1) & !COL_Y_HI_MASK) | (spread_4z_to_lo(az4) << 15);

            let h = ore_w & xm & xp & ym & yp & zm & zp;
            out_hidden[idx] = h;
            hidden_total += h.count_ones() as i32;
        }
    }

    hidden_total
}

ffi_export! { -1;
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_compute_hidden_ores_mask64(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    pal_flags_ptr: *const u8,
    palette_len: i32,
    boundary_planes96_ptr: *const u16,
    border_opaque_default: i32,
    out_hidden64_ptr: *mut u64,
) -> i32 {
    if src_words_ptr.is_null()
        || pal_flags_ptr.is_null()
        || out_hidden64_ptr.is_null()
        || src_words_len <= 0
        || palette_len <= 0
        || src_bits <= 0
        || src_bits > 16
    {
        return -1;
    }
    let src_bits_u = src_bits as u32;
    let src_entries = (32 / src_bits_u) as usize;
    let src_mask = ((1u64 << src_bits_u) - 1) as u32;
    let needed_words = SECTION_SIZE.div_ceil(src_entries);
    if (src_words_len as usize) < needed_words {
        return -1;
    }
    let src_words = unsafe { std::slice::from_raw_parts(src_words_ptr, needed_words) };
    let pal_flags = unsafe { std::slice::from_raw_parts(pal_flags_ptr, palette_len as usize) };
    let bp = if boundary_planes96_ptr.is_null() {
        None
    } else {
        Some(unsafe { &*(boundary_planes96_ptr as *const [u16; 96]) })
    };
    let out_hidden = unsafe { &mut *(out_hidden64_ptr as *mut [u64; 64]) };
    compute_section_hidden_ore_mask64(
        src_words,
        src_bits_u,
        src_entries,
        src_mask,
        pal_flags,
        bp,
        border_opaque_default != 0,
        out_hidden,
    )
}
}

ffi_export! { -1;
/// Fused 64-bit bitmask 3D Anti-Xray occlusion + single-pass Bedrock network subchunk writer.
///
/// Replaces ONLY `XRAY_PAL_ORE` cells whose 6 orthogonal neighbors are all `XRAY_PAL_OPAQUE`
/// with `replacement_net_id` (e.g. stone or deepslate runtime/hash ID), while preserving
/// surface-exposed ores and maintaining exact Bedrock network palette rules (`air_net_id` at slot 0,
/// first-use discovery order across cells `0..4096`, alias merging, minimum `V2..V16` width).
///
/// When zero hidden ores exist in the section, delegates directly to `nukkit_chunk_write_network_section`
/// so non-ore sections incur zero extra repacking overhead.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_network_section_xray64(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    local_net_ids_ptr: *const i32,
    pal_flags_ptr: *const u8,
    palette_len: i32,
    air_net_id: i32,
    replacement_net_id: i32,
    boundary_planes96_ptr: *const u16,
    border_opaque_default: i32,
    out_ptr: *mut u8,
    out_cap: i32,
) -> i32 {
    if src_words_ptr.is_null()
        || local_net_ids_ptr.is_null()
        || pal_flags_ptr.is_null()
        || out_ptr.is_null()
        || src_words_len <= 0
        || palette_len <= 0
        || out_cap <= 0
        || src_bits <= 0
        || src_bits > 16
    {
        return -1;
    }
    let src_bits_u = src_bits as u32;
    let src_entries = (32 / src_bits_u) as usize;
    let src_mask = ((1u64 << src_bits_u) - 1) as u32;
    let needed_words = SECTION_SIZE.div_ceil(src_entries);
    if (src_words_len as usize) < needed_words {
        return -1;
    }

    let src_words = unsafe { std::slice::from_raw_parts(src_words_ptr, needed_words) };
    let local_net_ids = unsafe { std::slice::from_raw_parts(local_net_ids_ptr, palette_len as usize) };
    let pal_flags = unsafe { std::slice::from_raw_parts(pal_flags_ptr, palette_len as usize) };
    let bp = if boundary_planes96_ptr.is_null() {
        None
    } else {
        Some(unsafe { &*(boundary_planes96_ptr as *const [u16; 96]) })
    };

    let mut hidden = [0u64; 64];
    let hidden_count = compute_section_hidden_ore_mask64(
        src_words,
        src_bits_u,
        src_entries,
        src_mask,
        pal_flags,
        bp,
        border_opaque_default != 0,
        &mut hidden,
    );
    if hidden_count < 0 {
        return hidden_count;
    }
    if hidden_count == 0 {
        return unsafe {
            nukkit_chunk_write_network_section(
                src_words_ptr,
                src_words_len,
                src_bits,
                local_net_ids_ptr,
                palette_len,
                air_net_id,
                out_ptr,
                out_cap,
            )
        };
    }

    let out = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_cap as usize) };
    let pal_len = palette_len as usize;

    CHUNK_SCRATCH.with(|cell| {
        let mut sc = cell.borrow_mut();
        sc.reset(pal_len + 1);
        sc.net_palette.push(air_net_id);
        let mut use_ht = false;
        let mut repl_slot: i32 = -1;

        // Pass 1: discover network palette slots in exact 0..4096 cell order, taking `hidden` into account.
        let mut cell_idx = 0usize;
        for &sw in src_words {
            let limit = SECTION_SIZE.min(cell_idx + src_entries);
            let mut word = sw;
            while cell_idx < limit {
                let local = (word & src_mask) as usize;
                word >>= src_bits_u;
                let is_hidden = ((hidden[cell_idx >> 6] >> (cell_idx & 63)) & 1) != 0;
                if is_hidden {
                    if repl_slot < 0 {
                        let slot = if use_ht {
                            sc.ht_get_or_insert(replacement_net_id)
                        } else if let Some(p) = sc.net_palette.iter().position(|&x| x == replacement_net_id) {
                            p
                        } else {
                            let p = sc.net_palette.len();
                            sc.net_palette.push(replacement_net_id);
                            if sc.net_palette.len() > LINEAR_PALETTE_LIMIT {
                                sc.init_ht(pal_len + 2);
                                use_ht = true;
                            }
                            p
                        };
                        repl_slot = slot as i32;
                    }
                } else if sc.net_index[local] < 0 {
                    let net_id = local_net_ids[local];
                    let slot = if use_ht {
                        sc.ht_get_or_insert(net_id)
                    } else if let Some(p) = sc.net_palette.iter().position(|&x| x == net_id) {
                        p
                    } else {
                        let p = sc.net_palette.len();
                        sc.net_palette.push(net_id);
                        if sc.net_palette.len() > LINEAR_PALETTE_LIMIT {
                            sc.init_ht(pal_len + 2);
                            use_ht = true;
                        }
                        p
                    };
                    sc.net_index[local] = slot as i32;
                }
                cell_idx += 1;
            }
        }

        let net_pal_size = sc.net_palette.len();
        let (dst_bits, dst_entries, out_word_count) = select_network_version(net_pal_size);
        let word_bytes = out_word_count * 4;
        let worst_needed = 1 + word_bytes + (net_pal_size + 1) * 5;
        if out.len() < worst_needed {
            return -2;
        }

        out[0] = (dst_bits << 1) | 1;
        let mut pos = 1usize;

        let dst_bits_u = dst_bits as u32;
        let repl_u = repl_slot.max(0) as u32;
        let mut src_w_idx = 0usize;
        let mut src_slot = 0usize;
        let mut src_word = src_words[0];
        let mut c_idx = 0usize;

        for _ in 0..out_word_count {
            let mut out_word = 0u32;
            let mut dst_shift = 0u32;
            let limit = SECTION_SIZE.min(c_idx + dst_entries);
            while c_idx < limit {
                if src_slot == src_entries {
                    src_w_idx += 1;
                    src_word = src_words[src_w_idx];
                    src_slot = 0;
                }
                let local = (src_word & src_mask) as usize;
                src_word >>= src_bits_u;
                src_slot += 1;

                let is_hidden = ((hidden[c_idx >> 6] >> (c_idx & 63)) & 1) != 0;
                let mapped = if is_hidden {
                    repl_u
                } else {
                    sc.net_index[local].max(0) as u32
                };
                out_word |= mapped << dst_shift;
                dst_shift += dst_bits_u;
                c_idx += 1;
            }
            out[pos..pos + 4].copy_from_slice(&out_word.to_le_bytes());
            pos += 4;
        }

        if !put_zigzag_varint(out, &mut pos, net_pal_size as i32) {
            return -2;
        }
        for &net_id in &sc.net_palette {
            if !put_zigzag_varint(out, &mut pos, net_id) {
                return -2;
            }
        }
        pos as i32
    })
}
}

ffi_export! { -1;
/// Serializes an entire column of `sec_count` (`1..=32`) 3D biome `PalettedBlockStorage` sections
/// into `dst_ptr[0..dst_cap]` in a single FFM call (`NetworkChunkSerializer.BiomePayload`).
///
/// `sec_desc_ptr` holds `5 * sec_count` `i32` entries (`5` per section `s`):
/// - `desc[5*s + 0]`: if `>= 0`, `header_byte` (`(bits << 1) | 1`); if `< 0`, back-reference to copy
///   already-encoded section `ref_sec = (-desc[5*s] - 1)` (`0 <= ref_sec < s`) verbatim!
/// - `desc[5*s + 1]`: `words_off` inside `all_words` (`0` for `V0`)
/// - `desc[5*s + 2]`: `words_len` (`0` for `V0`)
/// - `desc[5*s + 3]`: `pal_off` inside `all_pal`
/// - `desc[5*s + 4]`: `pal_len` (`>= 1`)
///
/// Returns total bytes written (`>= 0`), `-1` on invalid arguments, or `-2` on insufficient capacity.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_biomes_3d_batch(
    sec_count: i32,
    sec_desc_ptr: *const i32,
    all_words_ptr: *const u32,
    all_words_len: i32,
    all_pal_ptr: *const i32,
    all_pal_len: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
) -> i32 {
    if sec_count < 0 || sec_count > 32 || dst_cap < 0 || all_words_len < 0 || all_pal_len < 0 {
        return -1;
    }
    if sec_count == 0 {
        return 0;
    }
    if sec_desc_ptr.is_null()
        || dst_ptr.is_null()
        || (all_words_len > 0 && all_words_ptr.is_null())
        || (all_pal_len > 0 && all_pal_ptr.is_null())
    {
        return -1;
    }

    let sc = sec_count as usize;
    let desc = unsafe { std::slice::from_raw_parts(sec_desc_ptr, sc * 5) };
    let all_words = if all_words_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(all_words_ptr, all_words_len as usize) }
    };
    let all_pal = if all_pal_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(all_pal_ptr, all_pal_len as usize) }
    };
    let out = unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) };

    let mut sec_starts = [0usize; 32];
    let mut sec_lens = [0usize; 32];
    let mut pos = 0usize;

    for s in 0..sc {
        let d0 = desc[s * 5];
        if d0 < 0 {
            let ref_idx = (-d0 - 1) as usize;
            if ref_idx >= s {
                return -1;
            }
            let r_start = sec_starts[ref_idx];
            let r_len = sec_lens[ref_idx];
            let Some(end_pos) = pos.checked_add(r_len) else {
                return -1;
            };
            if end_pos > out.len() {
                return -2;
            }
            out.copy_within(r_start..r_start + r_len, pos);
            sec_starts[s] = pos;
            sec_lens[s] = r_len;
            pos = end_pos;
            continue;
        }

        let w_off = desc[s * 5 + 1];
        let w_len = desc[s * 5 + 2];
        let p_off = desc[s * 5 + 3];
        let p_len = desc[s * 5 + 4];
        if w_off < 0 || w_len < 0 || p_off < 0 || p_len <= 0 {
            return -1;
        }
        let w_off_u = w_off as usize;
        let w_len_u = w_len as usize;
        let p_off_u = p_off as usize;
        let p_len_u = p_len as usize;
        if w_off_u.checked_add(w_len_u).is_none_or(|e| e > all_words.len())
            || p_off_u.checked_add(p_len_u).is_none_or(|e| e > all_pal.len())
        {
            return -1;
        }

        let start_pos = pos;
        let word_bytes = w_len_u * 4;
        if pos.checked_add(1 + word_bytes).is_none_or(|e| e > out.len()) {
            return -2;
        }
        out[pos] = (d0 & 0xFF) as u8;
        pos += 1;

        if w_len_u > 0 {
            #[cfg(target_endian = "little")]
            unsafe {
                std::ptr::copy_nonoverlapping(
                    all_words.as_ptr().add(w_off_u) as *const u8,
                    out.as_mut_ptr().add(pos),
                    word_bytes,
                );
            }
            #[cfg(target_endian = "big")]
            {
                for (i, &w) in all_words[w_off_u..w_off_u + w_len_u].iter().enumerate() {
                    let off = pos + i * 4;
                    out[off..off + 4].copy_from_slice(&w.to_le_bytes());
                }
            }
            pos += word_bytes;
            if !put_zigzag_varint(out, &mut pos, p_len) {
                return -2;
            }
        }

        for &id in &all_pal[p_off_u..p_off_u + p_len_u] {
            if !put_zigzag_varint(out, &mut pos, id) {
                return -2;
            }
        }

        sec_starts[s] = start_pos;
        sec_lens[s] = pos - start_pos;
    }

    i32::try_from(pos).unwrap_or(-2)
}
}

ffi_export! { -1;
/// Unpacks 4,096 paletted subchunk cells (`V1..V16`, Pow2 or Padded `BitArray`) directly into
/// `out_res4096_ptr[0..4096]` using `pal_res_ptr[0..pal_len]` blast resistances (`Explosion`
/// section-versioned resistance cache).
///
/// Returns `0` on success, `-1` on invalid arguments, or `-2` if any cell references a palette
/// index `>= pal_len`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_unpack_blast_resistances(
    words_ptr: *const u32,
    words_len: i32,
    bits_per_entry: i32,
    pal_res_ptr: *const f64,
    pal_len: i32,
    out_res4096_ptr: *mut f64,
) -> i32 {
    if words_ptr.is_null()
        || pal_res_ptr.is_null()
        || out_res4096_ptr.is_null()
        || words_len <= 0
        || pal_len <= 0
    {
        return -1;
    }
    let (epw, expected_words): (usize, usize) = match bits_per_entry {
        1 => (32, 128),
        2 => (16, 256),
        3 => (10, 410),
        4 => (8, 512),
        5 => (6, 683),
        6 => (5, 820),
        8 => (4, 1024),
        16 => (2, 2048),
        _ => return -1,
    };
    if (words_len as usize) < expected_words {
        return -1;
    }

    let words = unsafe { std::slice::from_raw_parts(words_ptr, expected_words) };
    let pal = unsafe { std::slice::from_raw_parts(pal_res_ptr, pal_len as usize) };
    let out = unsafe { std::slice::from_raw_parts_mut(out_res4096_ptr, SECTION_SIZE) };
    let plen = pal.len();

    match bits_per_entry {
        1 => {
            if plen < 2 {
                let r0 = pal[0];
                for &w in words {
                    if w != 0 {
                        return -2;
                    }
                }
                out.fill(r0);
                return 0;
            }
            let r0 = pal[0];
            let r1 = pal[1];
            let mut idx = 0usize;
            for &w in words {
                let mut v = w;
                for _ in 0..32 {
                    out[idx] = if (v & 1) == 0 { r0 } else { r1 };
                    v >>= 1;
                    idx += 1;
                }
            }
            0
        }
        2 => {
            let mut idx = 0usize;
            for &w in words {
                let mut v = w;
                for _ in 0..16 {
                    let s = (v & 3) as usize;
                    if s >= plen {
                        return -2;
                    }
                    out[idx] = pal[s];
                    v >>= 2;
                    idx += 1;
                }
            }
            0
        }
        4 => {
            let mut idx = 0usize;
            for &w in words {
                let mut v = w;
                for _ in 0..8 {
                    let s = (v & 0xF) as usize;
                    if s >= plen {
                        return -2;
                    }
                    out[idx] = pal[s];
                    v >>= 4;
                    idx += 1;
                }
            }
            0
        }
        8 => {
            let mut idx = 0usize;
            for &w in words {
                let mut v = w;
                for _ in 0..4 {
                    let s = (v & 0xFF) as usize;
                    if s >= plen {
                        return -2;
                    }
                    out[idx] = pal[s];
                    v >>= 8;
                    idx += 1;
                }
            }
            0
        }
        _ => {
            let bits = bits_per_entry as u32;
            let mask = (1u32 << bits) - 1;
            let mut idx = 0usize;
            for &w in words {
                let mut v = w;
                let rem = (SECTION_SIZE - idx).min(epw);
                for _ in 0..rem {
                    let s = (v & mask) as usize;
                    if s >= plen {
                        return -2;
                    }
                    out[idx] = pal[s];
                    v >>= bits;
                    idx += 1;
                }
            }
            0
        }
    }
}
}

const XXH64_PRIME1: u64 = 0x9E37_79B1_85EB_CA87;
const XXH64_PRIME2: u64 = 0xC2B2_AE3D_27D4_EB4F;
const XXH64_PRIME3: u64 = 0x1656_67B1_9E37_79F9;
const XXH64_PRIME4: u64 = 0x85EB_CA77_C2B2_AE63;
const XXH64_PRIME5: u64 = 0x27D4_EB2F_1656_67C5;

#[inline(always)]
fn xxh64_round(acc: u64, value: u64) -> u64 {
    acc.wrapping_add(value.wrapping_mul(XXH64_PRIME2))
        .rotate_left(31)
        .wrapping_mul(XXH64_PRIME1)
}

#[inline(always)]
fn xxh64_merge_round(acc: u64, value: u64) -> u64 {
    (acc ^ xxh64_round(0, value))
        .wrapping_mul(XXH64_PRIME1)
        .wrapping_add(XXH64_PRIME4)
}

ffi_export! { 0;
/// Non-streaming 64-bit `xxHash64` (Yann Collet reference spec, bit-exact match for `XXHash64.hash`)
/// used for Bedrock ClientBlobCache subchunk & biome content-addressing hashes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_hash_xxh64(
    seed: u64,
    data_ptr: *const u8,
    data_len: i32,
) -> u64 {
    if data_len <= 0 || data_ptr.is_null() {
        let mut h = seed.wrapping_add(XXH64_PRIME5);
        h ^= h >> 33;
        h = h.wrapping_mul(XXH64_PRIME2);
        h ^= h >> 29;
        h = h.wrapping_mul(XXH64_PRIME3);
        h ^= h >> 32;
        return h;
    }
    let len = data_len as usize;
    let data = unsafe { std::slice::from_raw_parts(data_ptr, len) };
    let mut i = 0usize;
    let mut h = if len >= 32 {
        let mut v1 = seed.wrapping_add(XXH64_PRIME1).wrapping_add(XXH64_PRIME2);
        let mut v2 = seed.wrapping_add(XXH64_PRIME2);
        let mut v3 = seed;
        let mut v4 = seed.wrapping_sub(XXH64_PRIME1);
        let limit = len - 32;
        while i <= limit {
            let p = unsafe { data.as_ptr().add(i) };
            let k1 = u64::from_le(unsafe { std::ptr::read_unaligned(p as *const u64) });
            let k2 = u64::from_le(unsafe { std::ptr::read_unaligned(p.add(8) as *const u64) });
            let k3 = u64::from_le(unsafe { std::ptr::read_unaligned(p.add(16) as *const u64) });
            let k4 = u64::from_le(unsafe { std::ptr::read_unaligned(p.add(24) as *const u64) });
            v1 = xxh64_round(v1, k1);
            v2 = xxh64_round(v2, k2);
            v3 = xxh64_round(v3, k3);
            v4 = xxh64_round(v4, k4);
            i += 32;
        }
        let mut acc = v1
            .rotate_left(1)
            .wrapping_add(v2.rotate_left(7))
            .wrapping_add(v3.rotate_left(12))
            .wrapping_add(v4.rotate_left(18));
        acc = xxh64_merge_round(acc, v1);
        acc = xxh64_merge_round(acc, v2);
        acc = xxh64_merge_round(acc, v3);
        xxh64_merge_round(acc, v4)
    } else {
        seed.wrapping_add(XXH64_PRIME5)
    };

    h = h.wrapping_add(len as u64);

    while len - i >= 8 {
        let k1 = u64::from_le(unsafe { std::ptr::read_unaligned(data.as_ptr().add(i) as *const u64) });
        h ^= xxh64_round(0, k1);
        h = h
            .rotate_left(27)
            .wrapping_mul(XXH64_PRIME1)
            .wrapping_add(XXH64_PRIME4);
        i += 8;
    }
    if len - i >= 4 {
        let k1 = u32::from_le(unsafe { std::ptr::read_unaligned(data.as_ptr().add(i) as *const u32) }) as u64;
        h ^= k1.wrapping_mul(XXH64_PRIME1);
        h = h
            .rotate_left(23)
            .wrapping_mul(XXH64_PRIME2)
            .wrapping_add(XXH64_PRIME3);
        i += 4;
    }
    while i < len {
        h ^= (data[i] as u64).wrapping_mul(XXH64_PRIME5);
        h = h.rotate_left(11).wrapping_mul(XXH64_PRIME1);
        i += 1;
    }

    h ^= h >> 33;
    h = h.wrapping_mul(XXH64_PRIME2);
    h ^= h >> 29;
    h = h.wrapping_mul(XXH64_PRIME3);
    h ^= h >> 32;
    h
}
}

ffi_export! { -1;
/// Branchless SIMD-friendly projection of a 256-entry chunk heightMap (`i16[256]`) into a
/// subchunk relative heightMap (`i8[256]`, clamped to `-1..=16`) matching `SubChunkRequestProcessor.computeHeightMap`.
///
/// Returns:
/// - `1` (`HAS_DATA`): `out_map256_ptr[0..256]` populated with relative heights in `-1..=16`
/// - `2` (`TOO_HIGH`): all 256 columns are `> sub_world_y + 15` (`16`)
/// - `3` (`TOO_LOW`): all 256 columns are `< sub_world_y` (`-1`)
/// - `-1`: null pointers
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_project_subchunk_heightmap(
    heights256_ptr: *const i16,
    min_block_y: i32,
    sub_world_y: i32,
    out_map256_ptr: *mut i8,
) -> i32 {
    if heights256_ptr.is_null() || out_map256_ptr.is_null() {
        return -1;
    }
    let heights = unsafe { std::slice::from_raw_parts(heights256_ptr, 256) };
    let out = unsafe { std::slice::from_raw_parts_mut(out_map256_ptr, 256) };
    let mut min_val = 16i32;
    let mut max_val = -1i32;
    for i in 0..256 {
        let rel = (heights[i] as i32).wrapping_add(min_block_y).wrapping_sub(sub_world_y);
        let clamped = rel.clamp(-1, 16);
        if clamped < min_val {
            min_val = clamped;
        }
        if clamped > max_val {
            max_val = clamped;
        }
        out[i] = clamped as i8;
    }
    if min_val == 16 {
        2
    } else if max_val == -1 {
        3
    } else {
        1
    }
}
}

ffi_export! { -1;
/// Writes a persisted LevelDB storage prefix (`header_byte` + optional `words_len` LE `u32` words
/// + optional LE `i32` `pal_header_count` + optional `pal_ints_len` LE `i32` runtime palette entries)
/// into `dst_ptr[0..dst_cap]` in a single native pass (`StateBlockStorage.writeToStorage` and
/// `PalettedBlockStorage.writeToStorage`).
///
/// Returns bytes written `>= 1`, `-1` on invalid arguments, or `-2` on insufficient capacity.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_storage_words(
    header_byte: i32,
    words_ptr: *const u32,
    words_len: i32,
    write_pal_header: i32,
    pal_header_count: i32,
    pal_ints_ptr: *const i32,
    pal_ints_len: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
) -> i32 {
    if words_len < 0
        || pal_ints_len < 0
        || dst_cap <= 0
        || dst_ptr.is_null()
        || (words_len > 0 && words_ptr.is_null())
        || (pal_ints_len > 0 && pal_ints_ptr.is_null())
    {
        return -1;
    }
    let w_len = words_len as usize;
    let p_len = pal_ints_len as usize;
    let has_pal_hdr = write_pal_header != 0;
    let Some(w_bytes) = w_len.checked_mul(4) else {
        return -1;
    };
    let Some(p_bytes) = p_len.checked_mul(4) else {
        return -1;
    };
    let total = 1usize
        .saturating_add(w_bytes)
        .saturating_add(if has_pal_hdr { 4 } else { 0 })
        .saturating_add(p_bytes);
    if (dst_cap as usize) < total {
        return -2;
    }
    let out = unsafe { std::slice::from_raw_parts_mut(dst_ptr, total) };
    out[0] = (header_byte & 0xFF) as u8;
    let mut pos = 1usize;

    if w_len > 0 {
        #[cfg(target_endian = "little")]
        unsafe {
            std::ptr::copy_nonoverlapping(words_ptr as *const u8, out.as_mut_ptr().add(pos), w_bytes);
        }
        #[cfg(target_endian = "big")]
        {
            let words = unsafe { std::slice::from_raw_parts(words_ptr, w_len) };
            for (i, &w) in words.iter().enumerate() {
                out[pos + i * 4..pos + i * 4 + 4].copy_from_slice(&w.to_le_bytes());
            }
        }
        pos += w_bytes;
    }
    if has_pal_hdr {
        out[pos..pos + 4].copy_from_slice(&pal_header_count.to_le_bytes());
        pos += 4;
    }
    if p_len > 0 {
        #[cfg(target_endian = "little")]
        unsafe {
            std::ptr::copy_nonoverlapping(pal_ints_ptr as *const u8, out.as_mut_ptr().add(pos), p_bytes);
        }
        #[cfg(target_endian = "big")]
        {
            let pal = unsafe { std::slice::from_raw_parts(pal_ints_ptr, p_len) };
            for (i, &v) in pal.iter().enumerate() {
                out[pos + i * 4..pos + i * 4 + 4].copy_from_slice(&v.to_le_bytes());
            }
        }
        pos += p_bytes;
    }
    i32::try_from(pos).unwrap_or(-2)
}
}

ffi_export! { -1;
/// Serializes an entire LevelDB `Data3d` record (`256` LE `i16` heightMap entries + `sec_count`
/// persisted 3D biome sections with automatic `0xFF` `COPY_LAST_MARKER` deduplication) directly into
/// `dst_ptr[0..dst_cap]` in a single FFM call (`Data3dSerializer.serialize`).
///
/// `sec_desc_ptr` holds `5 * sec_count` `i32` entries (`5` per section `s`):
/// - `desc[5*s + 0]`: `-2` for explicit `COPY_LAST_MARKER` (`s > 0`), or `>= 0` for `header_byte` (`(bits << 1) | 1`)
/// - `desc[5*s + 1]`: `words_off` inside `all_words` (`0` for `V0`)
/// - `desc[5*s + 2]`: `words_len` (`0` for `V0`)
/// - `desc[5*s + 3]`: `pal_off` inside `all_pal`
/// - `desc[5*s + 4]`: `pal_len` (`>= 1` when `desc[5*s] >= 0`)
///
/// When `s > 0` and the newly encoded section bytes match the most recently encoded non-copy section
/// byte-for-byte, Rust automatically collapses it to the 1-byte `0xFF` `COPY_LAST_MARKER`!
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_data3d_batch(
    heights256_ptr: *const i16,
    sec_count: i32,
    sec_desc_ptr: *const i32,
    all_words_ptr: *const u32,
    all_words_len: i32,
    all_pal_ptr: *const i32,
    all_pal_len: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
) -> i32 {
    if heights256_ptr.is_null()
        || sec_count < 0
        || sec_count > 32
        || dst_cap < 512
        || dst_ptr.is_null()
        || all_words_len < 0
        || all_pal_len < 0
        || (sec_count > 0 && sec_desc_ptr.is_null())
        || (all_words_len > 0 && all_words_ptr.is_null())
        || (all_pal_len > 0 && all_pal_ptr.is_null())
    {
        return -1;
    }

    let sc = sec_count as usize;
    let desc = if sc == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(sec_desc_ptr, sc * 5) }
    };
    let all_words = if all_words_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(all_words_ptr, all_words_len as usize) }
    };
    let all_pal = if all_pal_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(all_pal_ptr, all_pal_len as usize) }
    };
    let out = unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) };

    // 1. Write 256 LE i16 heightMap entries (512 bytes)
    #[cfg(target_endian = "little")]
    unsafe {
        std::ptr::copy_nonoverlapping(heights256_ptr as *const u8, out.as_mut_ptr(), 512);
    }
    #[cfg(target_endian = "big")]
    {
        let heights = unsafe { std::slice::from_raw_parts(heights256_ptr, 256) };
        for (i, &h) in heights.iter().enumerate() {
            out[i * 2..i * 2 + 2].copy_from_slice(&h.to_le_bytes());
        }
    }

    let mut pos = 512usize;
    let mut has_last = false;
    let mut last_start = 0usize;
    let mut last_end = 0usize;

    for s in 0..sc {
        let d0 = desc[s * 5];
        if d0 == -2 {
            if !has_last {
                return -1;
            }
            if pos >= out.len() {
                return -2;
            }
            out[pos] = 0xFF;
            pos += 1;
            continue;
        }
        if d0 < 0 {
            return -1;
        }
        let w_off = desc[s * 5 + 1];
        let w_len = desc[s * 5 + 2];
        let p_off = desc[s * 5 + 3];
        let p_len = desc[s * 5 + 4];
        if w_off < 0 || w_len < 0 || p_off < 0 || p_len <= 0 {
            return -1;
        }
        let w_off_u = w_off as usize;
        let w_len_u = w_len as usize;
        let p_off_u = p_off as usize;
        let p_len_u = p_len as usize;
        if w_off_u.checked_add(w_len_u).is_none_or(|e| e > all_words.len())
            || p_off_u.checked_add(p_len_u).is_none_or(|e| e > all_pal.len())
        {
            return -1;
        }
        let w_bytes = w_len_u * 4;
        let p_bytes = p_len_u * 4;
        let sec_bytes = 1 + w_bytes + (if w_len_u > 0 { 4 } else { 0 }) + p_bytes;
        let Some(end_pos) = pos.checked_add(sec_bytes) else {
            return -1;
        };
        if end_pos > out.len() {
            return -2;
        }

        let start_pos = pos;
        out[pos] = (d0 & 0xFF) as u8;
        pos += 1;
        if w_len_u > 0 {
            #[cfg(target_endian = "little")]
            unsafe {
                std::ptr::copy_nonoverlapping(
                    all_words.as_ptr().add(w_off_u) as *const u8,
                    out.as_mut_ptr().add(pos),
                    w_bytes,
                );
            }
            #[cfg(target_endian = "big")]
            {
                for (i, &w) in all_words[w_off_u..w_off_u + w_len_u].iter().enumerate() {
                    out[pos + i * 4..pos + i * 4 + 4].copy_from_slice(&w.to_le_bytes());
                }
            }
            pos += w_bytes;
            out[pos..pos + 4].copy_from_slice(&p_len.to_le_bytes());
            pos += 4;
        }
        #[cfg(target_endian = "little")]
        unsafe {
            std::ptr::copy_nonoverlapping(
                all_pal.as_ptr().add(p_off_u) as *const u8,
                out.as_mut_ptr().add(pos),
                p_bytes,
            );
        }
        #[cfg(target_endian = "big")]
        {
            for (i, &v) in all_pal[p_off_u..p_off_u + p_len_u].iter().enumerate() {
                out[pos + i * 4..pos + i * 4 + 4].copy_from_slice(&v.to_le_bytes());
            }
        }
        pos += p_bytes;

        if has_last && (pos - start_pos) == (last_end - last_start) {
            let (head, tail) = out.split_at_mut(start_pos);
            if head[last_start..last_end] == tail[..pos - start_pos] {
                tail[0] = 0xFF;
                pos = start_pos + 1;
                continue;
            }
        }
        has_last = true;
        last_start = start_pos;
        last_end = pos;
    }

    i32::try_from(pos).unwrap_or(-2)
}
}

ffi_export! { -1;
/// Parses a persisted LevelDB `Data3d` record (`256` LE `i16` heightMap entries + `sec_count`
/// 3D biome sections including `V0`, `0xFF` `COPY_LAST_MARKER`, trailing EOF, and `V1..V16`)
/// in a single FFM call (`Data3dSerializer.deserialize`).
///
/// Writes `5 * sec_count` `i32` descriptors into `out_sec_desc5x_ptr`:
/// - `desc[5*s + 0]`: `-2` (`COPY_LAST_MARKER` / trailing EOF for `s > 0`), `0` (`V0`), or `bits` (`1,2,3,4,5,6,8,16`)
/// - `desc[5*s + 1]`: `words_off` inside `out_words_ptr`
/// - `desc[5*s + 2]`: `words_len`
/// - `desc[5*s + 3]`: `pal_off` inside `out_pal_ptr`
/// - `desc[5*s + 4]`: `pal_len`
///
/// Returns total words written (`>= 0`) on clean parse, `-2` on insufficient scratch capacity,
/// or `-1` on any malformed/negative-id/first-section-copy record so Java runs its exact exception/logger path.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_read_data3d_batch(
    src_ptr: *const u8,
    src_len: i32,
    sec_count: i32,
    out_heights256_ptr: *mut i16,
    out_sec_desc5x_ptr: *mut i32,
    out_words_ptr: *mut u32,
    out_words_cap: i32,
    out_pal_ptr: *mut i32,
    out_pal_cap: i32,
) -> i32 {
    if src_ptr.is_null()
        || src_len < 512
        || sec_count < 0
        || sec_count > 32
        || out_heights256_ptr.is_null()
        || (sec_count > 0 && out_sec_desc5x_ptr.is_null())
        || out_words_cap < 0
        || out_pal_cap < 0
        || (out_words_cap > 0 && out_words_ptr.is_null())
        || (out_pal_cap > 0 && out_pal_ptr.is_null())
    {
        return -1;
    }

    let src = unsafe { std::slice::from_raw_parts(src_ptr, src_len as usize) };
    let sc = sec_count as usize;
    let out_desc = if sc == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_sec_desc5x_ptr, sc * 5) }
    };
    let out_words = if out_words_cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_words_ptr, out_words_cap as usize) }
    };
    let out_pal = if out_pal_cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_pal_ptr, out_pal_cap as usize) }
    };

    #[cfg(target_endian = "little")]
    unsafe {
        std::ptr::copy_nonoverlapping(src.as_ptr(), out_heights256_ptr as *mut u8, 512);
    }
    #[cfg(target_endian = "big")]
    {
        let out_h = unsafe { std::slice::from_raw_parts_mut(out_heights256_ptr, 256) };
        for i in 0..256 {
            out_h[i] = i16::from_le_bytes([src[i * 2], src[i * 2 + 1]]);
        }
    }

    let mut pos = 512usize;
    let mut words_pos = 0usize;
    let mut pal_pos = 0usize;

    for s in 0..sc {
        let d_base = s * 5;
        if pos >= src.len() {
            if s == 0 {
                if pal_pos >= out_pal.len() {
                    return -2;
                }
                out_pal[pal_pos] = 0;
                out_desc[d_base] = 0;
                out_desc[d_base + 1] = 0;
                out_desc[d_base + 2] = 0;
                out_desc[d_base + 3] = pal_pos as i32;
                out_desc[d_base + 4] = 1;
                pal_pos += 1;
            } else {
                out_desc[d_base] = -2;
                out_desc[d_base + 1] = 0;
                out_desc[d_base + 2] = 0;
                out_desc[d_base + 3] = 0;
                out_desc[d_base + 4] = 0;
            }
            continue;
        }

        let header = src[pos];
        pos += 1;
        let bits = (header >> 1) as i32;
        if bits == 127 {
            if s == 0 {
                return -1;
            }
            out_desc[d_base] = -2;
            out_desc[d_base + 1] = 0;
            out_desc[d_base + 2] = 0;
            out_desc[d_base + 3] = 0;
            out_desc[d_base + 4] = 0;
            continue;
        }
        if bits == 0 {
            if pos + 4 > src.len() {
                return -1;
            }
            let single_id = i32::from_le_bytes([src[pos], src[pos + 1], src[pos + 2], src[pos + 3]]);
            if single_id < 0 {
                return -1;
            }
            pos += 4;
            if pal_pos >= out_pal.len() {
                return -2;
            }
            out_pal[pal_pos] = single_id;
            out_desc[d_base] = 0;
            out_desc[d_base + 1] = 0;
            out_desc[d_base + 2] = 0;
            out_desc[d_base + 3] = pal_pos as i32;
            out_desc[d_base + 4] = 1;
            pal_pos += 1;
            continue;
        }

        let (expected_words, max_entry): (usize, i32) = match bits {
            1 => (128, 1),
            2 => (256, 3),
            3 => (410, 7),
            4 => (512, 15),
            5 => (683, 31),
            6 => (820, 63),
            8 => (1024, 255),
            16 => (2048, 65535),
            _ => return -1,
        };
        let w_bytes = expected_words * 4;
        if pos.checked_add(w_bytes + 4).is_none_or(|e| e > src.len()) {
            return -1;
        }
        let pal_size = i32::from_le_bytes([
            src[pos + w_bytes],
            src[pos + w_bytes + 1],
            src[pos + w_bytes + 2],
            src[pos + w_bytes + 3],
        ]);
        if pal_size <= 0 || pal_size - 1 > max_entry {
            return -1;
        }
        let p_len_u = pal_size as usize;
        let p_bytes = p_len_u * 4;
        let Some(after_pal) = pos.checked_add(w_bytes + 4 + p_bytes) else {
            return -1;
        };
        if after_pal > src.len() {
            return -1;
        }
        if words_pos + expected_words > out_words.len() || pal_pos + p_len_u > out_pal.len() {
            return -2;
        }

        // Validate all palette IDs >= 0 before committing (negative IDs fall back to Java logger warning).
        let pal_src_off = pos + w_bytes + 4;
        for i in 0..p_len_u {
            let off = pal_src_off + i * 4;
            let id = i32::from_le_bytes([src[off], src[off + 1], src[off + 2], src[off + 3]]);
            if id < 0 {
                return -1;
            }
            out_pal[pal_pos + i] = id;
        }

        #[cfg(target_endian = "little")]
        unsafe {
            std::ptr::copy_nonoverlapping(
                src.as_ptr().add(pos),
                out_words.as_mut_ptr().add(words_pos) as *mut u8,
                w_bytes,
            );
        }
        #[cfg(target_endian = "big")]
        {
            for i in 0..expected_words {
                let off = pos + i * 4;
                out_words[words_pos + i] =
                    u32::from_le_bytes([src[off], src[off + 1], src[off + 2], src[off + 3]]);
            }
        }

        out_desc[d_base] = bits;
        out_desc[d_base + 1] = words_pos as i32;
        out_desc[d_base + 2] = expected_words as i32;
        out_desc[d_base + 3] = pal_pos as i32;
        out_desc[d_base + 4] = pal_size;
        words_pos += expected_words;
        pal_pos += p_len_u;
        pos = after_pal;
    }

    i32::try_from(words_pos).unwrap_or(-2)
}
}

ffi_export! { -1;
/// Zero-slice `ABI v14` entrypoints taking `(dst_base_ptr, dst_off, dst_cap)` so Java 22+ FFM
/// reuses cached whole-array `MemorySegment`s without allocating per-section `asSlice` wrappers.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_network_section_at(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    palette_net_ids_ptr: *const i32,
    palette_len: i32,
    air_net_id: i32,
    dst_base_ptr: *mut u8,
    dst_off: i32,
    dst_cap: i32,
) -> i32 {
    if dst_base_ptr.is_null() || dst_off < 0 || dst_cap < 0 {
        return -1;
    }
    unsafe {
        nukkit_chunk_write_network_section(
            src_words_ptr,
            src_words_len,
            src_bits,
            palette_net_ids_ptr,
            palette_len,
            air_net_id,
            dst_base_ptr.add(dst_off as usize),
            dst_cap,
        )
    }
}
}

ffi_export! { -1;
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_network_section_xray64_at(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    palette_net_ids_ptr: *const i32,
    palette_flags_ptr: *const u8,
    palette_len: i32,
    air_net_id: i32,
    replacement_net_id: i32,
    boundary_planes96_ptr: *const u16,
    border_opaque_default: i32,
    dst_base_ptr: *mut u8,
    dst_off: i32,
    dst_cap: i32,
) -> i32 {
    if dst_base_ptr.is_null() || dst_off < 0 || dst_cap < 0 {
        return -1;
    }
    unsafe {
        nukkit_chunk_write_network_section_xray64(
            src_words_ptr,
            src_words_len,
            src_bits,
            palette_net_ids_ptr,
            palette_flags_ptr,
            palette_len,
            air_net_id,
            replacement_net_id,
            boundary_planes96_ptr,
            border_opaque_default,
            dst_base_ptr.add(dst_off as usize),
            dst_cap,
        )
    }
}
}

ffi_export! { -1;
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_write_biomes_3d_batch_at(
    sec_count: i32,
    sec_desc5x_ptr: *const i32,
    all_words_ptr: *const u32,
    all_words_len: i32,
    all_pal_ptr: *const i32,
    all_pal_len: i32,
    dst_base_ptr: *mut u8,
    dst_off: i32,
    dst_cap: i32,
) -> i32 {
    if dst_base_ptr.is_null() || dst_off < 0 || dst_cap < 0 {
        return -1;
    }
    unsafe {
        nukkit_chunk_write_biomes_3d_batch(
            sec_count,
            sec_desc5x_ptr,
            all_words_ptr,
            all_words_len,
            all_pal_ptr,
            all_pal_len,
            dst_base_ptr.add(dst_off as usize),
            dst_cap,
        )
    }
}
}

// ---------- ABI v16: Runtime 3D Block-Light Removal/Spread BFS, Player View Orderer & Palette-Mask Cuboid ----------

const MAX_RUNTIME_LIGHT_SEC_SPAN: usize = 7; // 9 * 7 = 63 sections (fits in non-negative i64 bitmask)
const MAX_RUNTIME_LIGHT_CELLS: usize = MAX_LIGHT_SECTIONS * SECTION_SIZE; // 258,048

struct RuntimeBlockLightScratch {
    filters: Vec<u8>,
    rem_visited: Vec<u64>,
    spread_visited: Vec<u64>,
    rem_queue: Vec<u32>,
    spread_queue: Vec<u32>,
}

impl RuntimeBlockLightScratch {
    const fn new() -> Self {
        Self {
            filters: Vec::new(),
            rem_visited: Vec::new(),
            spread_visited: Vec::new(),
            rem_queue: Vec::new(),
            spread_queue: Vec::new(),
        }
    }

    fn prepare(&mut self, slot_count: usize) -> bool {
        let cells = slot_count * SECTION_SIZE;
        if self.filters.len() < cells {
            if self.filters.try_reserve(cells - self.filters.len()).is_err() {
                return false;
            }
            self.filters.resize(cells, 1);
        }
        let qwords = cells >> 6;
        if self.rem_visited.len() < qwords {
            if self.rem_visited.try_reserve(qwords - self.rem_visited.len()).is_err() {
                return false;
            }
            self.rem_visited.resize(qwords, 0);
        }
        if self.spread_visited.len() < qwords {
            if self.spread_visited.try_reserve(qwords - self.spread_visited.len()).is_err() {
                return false;
            }
            self.spread_visited.resize(qwords, 0);
        }
        if self.rem_queue.len() < MAX_RUNTIME_LIGHT_CELLS {
            if self
                .rem_queue
                .try_reserve_exact(MAX_RUNTIME_LIGHT_CELLS - self.rem_queue.len())
                .is_err()
            {
                return false;
            }
            self.rem_queue.resize(MAX_RUNTIME_LIGHT_CELLS, 0);
        }
        if self.spread_queue.len() < MAX_RUNTIME_LIGHT_CELLS {
            if self
                .spread_queue
                .try_reserve_exact(MAX_RUNTIME_LIGHT_CELLS - self.spread_queue.len())
                .is_err()
            {
                return false;
            }
            self.spread_queue.resize(MAX_RUNTIME_LIGHT_CELLS, 0);
        }
        true
    }
}

thread_local! {
    static RT_BL_SCRATCH: std::cell::RefCell<RuntimeBlockLightScratch> =
        const { std::cell::RefCell::new(RuntimeBlockLightScratch::new()) };
}

#[inline(always)]
fn ensure_runtime_bl_slot_ready(slot: usize, bl_ready_mask: &mut u64, bl_io: &mut [u8]) {
    let bit = 1u64 << slot;
    if (*bl_ready_mask & bit) == 0 {
        bl_io[(slot << 11)..((slot + 1) << 11)].fill(0);
        *bl_ready_mask |= bit;
    }
}

#[inline(always)]
fn ensure_visited_slot_ready(slot: usize, vis_ready_mask: &mut u64, vis: &mut [u64]) {
    let bit = 1u64 << slot;
    if (*vis_ready_mask & bit) == 0 {
        vis[(slot << 6)..((slot + 1) << 6)].fill(0);
        *vis_ready_mask |= bit;
    }
}

#[inline]
fn ensure_runtime_filters_slot_ready(
    slot: usize,
    unpacked_mask: &mut u64,
    meta: &[i32],
    all_words: &[u32],
    all_pal: &[u8],
    air_filter_u8: u8,
    filters_out: &mut [u8],
) -> Result<(), i32> {
    let bit = 1u64 << slot;
    if (*unpacked_mask & bit) != 0 {
        return Ok(());
    }
    let base = slot * 7;
    let flags = meta[base];
    let dst = &mut filters_out[(slot << 12)..((slot + 1) << 12)];
    if (flags & SEC_FLAG_EMPTY) != 0 {
        dst.fill(air_filter_u8);
        *unpacked_mask |= bit;
        return Ok(());
    }
    let words_off = meta[base + 1];
    let words_len = meta[base + 2];
    let src_bits = meta[base + 3];
    let singleton_idx = meta[base + 4];
    let pal_off = meta[base + 5];
    let pal_len = meta[base + 6];
    if pal_off < 0 || pal_len <= 0 {
        return Err(-1);
    }
    let p_start = pal_off as usize;
    let p_end = p_start.checked_add(pal_len as usize).ok_or(-1)?;
    if p_end > all_pal.len() {
        return Err(-1);
    }
    let pal = &all_pal[p_start..p_end];
    let plen = pal.len();

    if src_bits == 0 {
        if singleton_idx < 0 || (singleton_idx as usize) >= plen {
            return Err(-3);
        }
        dst.fill(pal[singleton_idx as usize] & 0x0F);
        *unpacked_mask |= bit;
        return Ok(());
    }

    let Some((bits_u, epw, needed_words)) = valid_section_width(src_bits) else {
        return Err(-1);
    };
    if words_off < 0 || words_len < (needed_words as i32) {
        return Err(-1);
    }
    let w_start = words_off as usize;
    let w_end = w_start.checked_add(needed_words).ok_or(-1)?;
    if w_end > all_words.len() {
        return Err(-1);
    }
    let sw = &all_words[w_start..w_end];
    let mask = ((1u64 << bits_u) - 1) as u32;
    let full_pal = bits_u < 32 && plen >= (1usize << bits_u);
    let zero_f = pal[0] & 0x0F;

    let mut cell = 0usize;
    for &raw_w in sw {
        let limit = SECTION_SIZE.min(cell + epw);
        if raw_w == 0 {
            dst[cell..limit].fill(zero_f);
            cell = limit;
            continue;
        }
        let mut word = raw_w;
        while cell < limit {
            let local = (word & mask) as usize;
            word >>= bits_u;
            if !full_pal && local >= plen {
                return Err(-3);
            }
            dst[cell] = pal[local] & 0x0F;
            cell += 1;
        }
    }
    *unpacked_mask |= bit;
    Ok(())
}

ffi_export! { -1;
/// Dynamic runtime 3D block-light darkness-removal & repropagation BFS across a `3×3 × sec_span`
/// (`48 × (sec_span * 16) × 48`) loaded `LevelDBChunk` window for `Level.updateBlockLight`.
///
/// Exact Nukkit `Level.updateBlockLight` two-phase semantics:
/// 1. Roots (`packed = gx | (gz << 6) | (gy << 12) | (new_level << 24)`): reads `old_level`,
///    skips unchanged roots, writes `new_level`, and seeds either `rem_queue` (`new < old`)
///    or `spread_queue` (`new > old`).
/// 2. Removal BFS (`(-X, +X, -Y, +Y, -Z, +Z)`): neighbors with `0 < cur < current_light` are
///    cleared to `0` (and enqueued if `cur > 1` & first time in `rem_visited`); surviving
///    neighbors with `cur >= current_light` are enqueued into `spread_queue` (if first time in
///    `spread_visited`).
/// 3. Propagation BFS: `light_level = node_light - light_filter[source]`; if `light_level >= 1`,
///    neighbors with `cur < light_level - 1` receive `light_level` and mark `spread_visited`
///    (enqueued if `light_level > 1`).
///
/// Operates exclusively on staged `bl_io` scratch memory: if any wave ever reaches outside the
/// `48 × (sec_span * 16) × 48` window (while within `[world_min_y..=world_max_y]`), returns `-2`
/// before Java commits anything so `Level.updateBlockLight` runs its global fallback identically.
///
/// Returns `modified_slot_mask >= 0` on success, or negative code (`-1`, `-2`, `-3`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_update_block_light_local(
    sec_span: i32,
    box_min_y: i32,
    world_min_y: i32,
    world_max_y: i32,
    sec_meta_ptr: *const i32,
    all_words_ptr: *const u32,
    all_words_len: i32,
    all_pal_ptr: *const u8,
    all_pal_len: i32,
    air_filter: i32,
    roots_ptr: *const i32,
    roots_count: i32,
    bl_io_ptr: *mut u8,
    bl_io_len: i32,
) -> i64 {
    if sec_span <= 0
        || (sec_span as usize) > MAX_RUNTIME_LIGHT_SEC_SPAN
        || world_min_y > world_max_y
        || sec_meta_ptr.is_null()
        || bl_io_ptr.is_null()
        || roots_count < 0
        || (roots_count > 0 && roots_ptr.is_null())
        || all_words_len < 0
        || all_pal_len < 0
        || (all_words_len > 0 && all_words_ptr.is_null())
        || (all_pal_len > 0 && all_pal_ptr.is_null())
    {
        return -1;
    }
    if roots_count == 0 {
        return 0;
    }
    let span = sec_span as usize;
    let slot_count = 9 * span;
    let y_span = (span * 16) as i32;
    let needed_bl = slot_count * 2048;
    if bl_io_len < (needed_bl as i32) {
        return -1;
    }

    let meta = unsafe { std::slice::from_raw_parts(sec_meta_ptr, slot_count * 7) };
    let all_words = if all_words_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(all_words_ptr, all_words_len as usize) }
    };
    let all_pal = if all_pal_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(all_pal_ptr, all_pal_len as usize) }
    };
    let roots = unsafe { std::slice::from_raw_parts(roots_ptr, roots_count as usize) };
    let bl_io = unsafe { std::slice::from_raw_parts_mut(bl_io_ptr, needed_bl) };
    let air_f = air_filter.clamp(0, 15) as u8;

    let run = |scratch: &mut RuntimeBlockLightScratch, bl_io: &mut [u8]| -> i64 {
        if !scratch.prepare(slot_count) {
            return -2;
        }
        let RuntimeBlockLightScratch {
            filters,
            rem_visited,
            spread_visited,
            rem_queue,
            spread_queue,
        } = scratch;

        let mut bl_ready_mask = 0u64;
        let mut unpacked_mask = 0u64;
        let mut modified_mask = 0u64;
        let mut rem_vis_ready = 0u64;
        let mut sp_vis_ready = 0u64;
        for s in 0..slot_count {
            if (meta[s * 7] & SEC_FLAG_HAS_EXISTING_BL) != 0 {
                bl_ready_mask |= 1u64 << s;
            }
        }

        let mut rem_head = 0usize;
        let mut rem_tail = 0usize;
        let mut sp_head = 0usize;
        let mut sp_tail = 0usize;

        // Seed roots
        for &packed in roots {
            let gx = (packed & 0x3F) as i32;
            let gz = ((packed >> 6) & 0x3F) as i32;
            let gy = ((packed >> 12) & 0xFFF) as i32;
            let new_level = ((packed >> 24) & 0x0F) as u8;
            if gx < 0 || gx >= 48 || gz < 0 || gz >= 48 || gy < 0 || gy >= y_span {
                return -1;
            }
            let world_y = box_min_y.saturating_add(gy);
            if world_y < world_min_y || world_y > world_max_y {
                continue;
            }
            let gx_u = gx as usize;
            let gz_u = gz as usize;
            let gy_u = gy as usize;
            let slot = (((gz_u >> 4) * 3 + (gx_u >> 4)) * span) + (gy_u >> 4);
            ensure_runtime_bl_slot_ready(slot, &mut bl_ready_mask, bl_io);
            let lx = gx_u & 15;
            let ly = gy_u & 15;
            let lz = gz_u & 15;
            let old_level = read_bl_nibble(bl_io, slot, lx, ly, lz);
            if old_level == new_level {
                continue;
            }
            write_bl_nibble(bl_io, slot, lx, ly, lz, new_level);
            modified_mask |= 1u64 << slot;
            let node = (slot << 12) | (ly << 8) | (lz << 4) | lx;
            let coord19 = (gx_u as u32) | ((gz_u as u32) << 6) | ((gy_u as u32) << 12);
            if new_level < old_level {
                ensure_visited_slot_ready(slot, &mut rem_vis_ready, rem_visited);
                let qw = node >> 6;
                let qb = 1u64 << (node & 63);
                if (rem_visited[qw] & qb) == 0 {
                    rem_visited[qw] |= qb;
                    rem_queue[rem_tail] = coord19 | ((old_level as u32) << 24);
                    rem_tail += 1;
                }
            } else {
                ensure_visited_slot_ready(slot, &mut sp_vis_ready, spread_visited);
                let qw = node >> 6;
                let qb = 1u64 << (node & 63);
                if (spread_visited[qw] & qb) == 0 {
                    spread_visited[qw] |= qb;
                    spread_queue[sp_tail] = coord19;
                    sp_tail += 1;
                }
            }
        }

        if rem_tail == 0 && sp_tail == 0 {
            return modified_mask as i64;
        }

        const DIRS: [(i32, i32, i32); 6] = [
            (-1, 0, 0),
            (1, 0, 0),
            (0, -1, 0),
            (0, 1, 0),
            (0, 0, -1),
            (0, 0, 1),
        ];

        // Phase 1: Darkness-removal BFS
        while rem_head < rem_tail {
            let entry = rem_queue[rem_head];
            rem_head += 1;
            let gx = (entry & 0x3F) as i32;
            let gz = ((entry >> 6) & 0x3F) as i32;
            let gy = ((entry >> 12) & 0xFFF) as i32;
            let current_light = ((entry >> 24) & 0x0F) as u8;

            for &(dx, dy, dz) in &DIRS {
                let ny = gy + dy;
                let world_ny = box_min_y.saturating_add(ny);
                if world_ny < world_min_y || world_ny > world_max_y {
                    continue;
                }
                let nx = gx + dx;
                let nz = gz + dz;
                if nx < 0 || nx >= 48 || nz < 0 || nz >= 48 || ny < 0 || ny >= y_span {
                    return -2;
                }
                let nx_u = nx as usize;
                let nz_u = nz as usize;
                let ny_u = ny as usize;
                let n_slot = (((nz_u >> 4) * 3 + (nx_u >> 4)) * span) + (ny_u >> 4);
                let nlx = nx_u & 15;
                let nly = ny_u & 15;
                let nlz = nz_u & 15;
                let cur = if (bl_ready_mask & (1u64 << n_slot)) == 0 {
                    0
                } else {
                    read_bl_nibble(bl_io, n_slot, nlx, nly, nlz)
                };
                if cur != 0 && cur < current_light {
                    write_bl_nibble(bl_io, n_slot, nlx, nly, nlz, 0);
                    modified_mask |= 1u64 << n_slot;
                    if cur > 1 {
                        ensure_visited_slot_ready(n_slot, &mut rem_vis_ready, rem_visited);
                        let n_node = (n_slot << 12) | (nly << 8) | (nlz << 4) | nlx;
                        let qw = n_node >> 6;
                        let qb = 1u64 << (n_node & 63);
                        if (rem_visited[qw] & qb) == 0 {
                            rem_visited[qw] |= qb;
                            let n_coord =
                                (nx_u as u32) | ((nz_u as u32) << 6) | ((ny_u as u32) << 12);
                            rem_queue[rem_tail] = n_coord | ((cur as u32) << 24);
                            rem_tail += 1;
                        }
                    }
                } else if cur >= current_light {
                    ensure_visited_slot_ready(n_slot, &mut sp_vis_ready, spread_visited);
                    let n_node = (n_slot << 12) | (nly << 8) | (nlz << 4) | nlx;
                    let qw = n_node >> 6;
                    let qb = 1u64 << (n_node & 63);
                    if (spread_visited[qw] & qb) == 0 {
                        spread_visited[qw] |= qb;
                        let n_coord =
                            (nx_u as u32) | ((nz_u as u32) << 6) | ((ny_u as u32) << 12);
                        spread_queue[sp_tail] = n_coord;
                        sp_tail += 1;
                    }
                }
            }
        }

        // Phase 2: Repropagation BFS
        while sp_head < sp_tail {
            let entry = spread_queue[sp_head];
            sp_head += 1;
            let gx = (entry & 0x3F) as i32;
            let gz = ((entry >> 6) & 0x3F) as i32;
            let gy = ((entry >> 12) & 0xFFF) as i32;
            let world_y = box_min_y.saturating_add(gy);
            if world_y < world_min_y || world_y > world_max_y {
                continue;
            }
            let gx_u = gx as usize;
            let gz_u = gz as usize;
            let gy_u = gy as usize;
            let slot = (((gz_u >> 4) * 3 + (gx_u >> 4)) * span) + (gy_u >> 4);
            let lx = gx_u & 15;
            let ly = gy_u & 15;
            let lz = gz_u & 15;
            let node_light = if (bl_ready_mask & (1u64 << slot)) == 0 {
                0
            } else {
                read_bl_nibble(bl_io, slot, lx, ly, lz) as i32
            };
            if node_light <= 0 {
                continue;
            }
            if let Err(code) = ensure_runtime_filters_slot_ready(
                slot,
                &mut unpacked_mask,
                meta,
                all_words,
                all_pal,
                air_f,
                filters,
            ) {
                return code as i64;
            }
            let filter_idx = (slot << 12) | (lx << 8) | (lz << 4) | ly;
            let light_filter = filters[filter_idx] as i32;
            let light_level = node_light - light_filter;
            if light_level < 1 {
                continue;
            }

            for &(dx, dy, dz) in &DIRS {
                let ny = gy + dy;
                let world_ny = box_min_y.saturating_add(ny);
                if world_ny < world_min_y || world_ny > world_max_y {
                    continue;
                }
                let nx = gx + dx;
                let nz = gz + dz;
                if nx < 0 || nx >= 48 || nz < 0 || nz >= 48 || ny < 0 || ny >= y_span {
                    return -2;
                }
                let nx_u = nx as usize;
                let nz_u = nz as usize;
                let ny_u = ny as usize;
                let n_slot = (((nz_u >> 4) * 3 + (nx_u >> 4)) * span) + (ny_u >> 4);
                let nlx = nx_u & 15;
                let nly = ny_u & 15;
                let nlz = nz_u & 15;
                let cur = if (bl_ready_mask & (1u64 << n_slot)) == 0 {
                    0
                } else {
                    read_bl_nibble(bl_io, n_slot, nlx, nly, nlz) as i32
                };
                if cur < light_level - 1 {
                    ensure_runtime_bl_slot_ready(n_slot, &mut bl_ready_mask, bl_io);
                    write_bl_nibble(bl_io, n_slot, nlx, nly, nlz, light_level as u8);
                    modified_mask |= 1u64 << n_slot;
                    ensure_visited_slot_ready(n_slot, &mut sp_vis_ready, spread_visited);
                    let n_node = (n_slot << 12) | (nly << 8) | (nlz << 4) | nlx;
                    let qw = n_node >> 6;
                    let qb = 1u64 << (n_node & 63);
                    if (spread_visited[qw] & qb) == 0 {
                        spread_visited[qw] |= qb;
                        if light_level > 1 {
                            let n_coord =
                                (nx_u as u32) | ((nz_u as u32) << 6) | ((ny_u as u32) << 12);
                            spread_queue[sp_tail] = n_coord;
                            sp_tail += 1;
                        }
                    }
                }
            }
        }

        modified_mask as i64
    };

    RT_BL_SCRATCH.with(|cell| {
        if let Ok(mut borrow) = cell.try_borrow_mut() {
            run(&mut borrow, bl_io)
        } else {
            let mut fallback = RuntimeBlockLightScratch::new();
            run(&mut fallback, bl_io)
        }
    })
}
}

pub const FOV_MODE_ZERO_SQRT_CONE: i32 = 0;
pub const FOV_MODE_EUCLIDEAN_COS: i32 = 1;
const MAX_PLAYER_VIEW_RADIUS: i32 = 32;
const MAX_PLAYER_VIEW_STRIDE: usize = ((MAX_PLAYER_VIEW_RADIUS as usize + 1) * 2) + 1; // 67
const MAX_PLAYER_VIEW_CELLS: usize = MAX_PLAYER_VIEW_STRIDE * MAX_PLAYER_VIEW_STRIDE; // 4,489
const MAX_PLAYER_VIEW_WORDS: usize = (MAX_PLAYER_VIEW_CELLS + 63) >> 6; // 71

ffi_export! { -1;
/// Zero-hash `[u64; 71]` stack-bitset player chunk view planner & unload-diff calculator
/// for `Player.orderChunks()` (`0 <= radius <= 32`).
///
/// Replaces `LongOpenHashSet` / `Long2ObjectOpenHashMap` construction, ~500 hash insertions,
/// ~500 `usedChunks.get` hash probes, and ~500 `lastChunk.remove` shift-deletions per call
/// with three linear cache-resident passes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_order_player_view(
    center_x: i32,
    center_z: i32,
    radius: i32,
    near_ring: i32,
    fov_mode: i32,
    dir_x: f64,
    dir_z: f64,
    fov_param: f64,
    offsets_ptr: *const i32,
    offsets_len: i32,
    used_keys_ptr: *const i64,
    used_count: i32,
    used_sent_bits_ptr: *const u64,
    used_sent_words: i32,
    out_load_ptr: *mut i64,
    out_load_cap: i32,
    out_unload_ptr: *mut i64,
    out_unload_cap: i32,
    out_counts2_ptr: *mut i32,
) -> i32 {
    if radius < 0
        || radius > MAX_PLAYER_VIEW_RADIUS
        || !matches!(fov_mode, FOV_MODE_ZERO_SQRT_CONE | FOV_MODE_EUCLIDEAN_COS)
        || offsets_len < 0
        || (offsets_len as usize) > MAX_PLAYER_VIEW_CELLS
        || (offsets_len > 0 && offsets_ptr.is_null())
        || used_count < 0
        || out_counts2_ptr.is_null()
        || out_load_cap < offsets_len
        || (offsets_len > 0 && out_load_ptr.is_null())
        || out_unload_cap < used_count
        || (used_count > 0 && out_unload_ptr.is_null())
    {
        return -1;
    }
    let needed_sent_words = ((used_count as usize) + 63) >> 6;
    if used_count > 0
        && (used_keys_ptr.is_null()
            || used_sent_bits_ptr.is_null()
            || used_sent_words < (needed_sent_words as i32))
    {
        return -1;
    }

    let grid_half = radius + 1;
    let grid_half_i64 = grid_half as i64;
    let stride = (grid_half * 2 + 1) as usize;
    let mut sent_bits = [0u64; MAX_PLAYER_VIEW_WORDS];
    let mut in_view_bits = [0u64; MAX_PLAYER_VIEW_WORDS];

    let used_keys = if used_count == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(used_keys_ptr, used_count as usize) }
    };
    let used_sent = if used_count == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(used_sent_bits_ptr, needed_sent_words) }
    };

    // Pass 1: Project already-sent (`Boolean.TRUE`) chunks inside the local view window into `sent_bits`.
    for (i, &key) in used_keys.iter().enumerate() {
        let is_sent = ((used_sent[i >> 6] >> (i & 63)) & 1) != 0;
        if !is_sent {
            continue;
        }
        let cx = (key >> 32) as i32;
        let cz = key as i32;
        let dx = (cx as i64) - (center_x as i64);
        let dz = (cz as i64) - (center_z as i64);
        if dx >= -grid_half_i64 && dx <= grid_half_i64 && dz >= -grid_half_i64 && dz <= grid_half_i64
        {
            let cell = (((dz as i32 + grid_half) as usize) * stride)
                + ((dx as i32 + grid_half) as usize);
            sent_bits[cell >> 6] |= 1u64 << (cell & 63);
        }
    }

    // Pass 2: Walk radial / spiral offsets, mark `in_view_bits`, and partition unsent chunks into near / inFov / outFov.
    let offsets = if offsets_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(offsets_ptr, offsets_len as usize) }
    };
    let out_load = if offsets_len == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_load_ptr, offsets_len as usize) }
    };

    let mut load_cursor = 0usize;
    let mut in_fov_idx_bits = [0u64; MAX_PLAYER_VIEW_WORDS];
    let mut out_fov_idx_bits = [0u64; MAX_PLAYER_VIEW_WORDS];

    for (idx, &packed) in offsets.iter().enumerate() {
        let dx = packed >> 16;
        let dz = (packed as i16) as i32;
        if dx < -grid_half || dx > grid_half || dz < -grid_half || dz > grid_half {
            return -1;
        }
        let cell = (((dz + grid_half) as usize) * stride) + ((dx + grid_half) as usize);
        in_view_bits[cell >> 6] |= 1u64 << (cell & 63);
        if ((sent_bits[cell >> 6] >> (cell & 63)) & 1) != 0 {
            continue;
        }

        if near_ring >= 0 && dx.abs() <= near_ring && dz.abs() <= near_ring {
            let chunk_x = center_x.wrapping_add(dx);
            let chunk_z = center_z.wrapping_add(dz);
            out_load[load_cursor] = ((chunk_x as i64) << 32) | ((chunk_z as u32) as i64);
            load_cursor += 1;
        } else {
            let in_fov = if fov_mode == FOV_MODE_ZERO_SQRT_CONE {
                let dot = dir_x * (dx as f64) + dir_z * (dz as f64);
                if dot <= 0.0 {
                    false
                } else {
                    let dist_sq = ((dx as i64) * (dx as i64) + (dz as i64) * (dz as i64)) as f64;
                    (dot * dot) >= (fov_param * dist_sq)
                }
            } else {
                let dist_sq_i64 = (dx as i64) * (dx as i64) + (dz as i64) * (dz as i64);
                if dist_sq_i64 < 16 {
                    true
                } else {
                    let len = (dist_sq_i64 as f64).sqrt();
                    let dot = dir_x * ((dx as f64) / len) + dir_z * ((dz as f64) / len);
                    dot >= fov_param
                }
            };
            if in_fov {
                in_fov_idx_bits[idx >> 6] |= 1u64 << (idx & 63);
            } else {
                out_fov_idx_bits[idx >> 6] |= 1u64 << (idx & 63);
            }
        }
    }

    let offset_words = (offsets.len() + 63) >> 6;
    for w_idx in 0..offset_words {
        let mut w = in_fov_idx_bits[w_idx];
        while w != 0 {
            let idx = (w_idx << 6) | (w.trailing_zeros() as usize);
            let packed = offsets[idx];
            let chunk_x = center_x.wrapping_add(packed >> 16);
            let chunk_z = center_z.wrapping_add((packed as i16) as i32);
            out_load[load_cursor] = ((chunk_x as i64) << 32) | ((chunk_z as u32) as i64);
            load_cursor += 1;
            w &= w - 1;
        }
    }
    for w_idx in 0..offset_words {
        let mut w = out_fov_idx_bits[w_idx];
        while w != 0 {
            let idx = (w_idx << 6) | (w.trailing_zeros() as usize);
            let packed = offsets[idx];
            let chunk_x = center_x.wrapping_add(packed >> 16);
            let chunk_z = center_z.wrapping_add((packed as i16) as i32);
            out_load[load_cursor] = ((chunk_x as i64) << 32) | ((chunk_z as u32) as i64);
            load_cursor += 1;
            w &= w - 1;
        }
    }
    let total_load = load_cursor;

    // Pass 3: Emit all `used_keys` outside `in_view_bits` into `out_unload` (deduplicating inside-window keys).
    let mut unload_len = 0usize;
    if used_count > 0 {
        let out_unload =
            unsafe { std::slice::from_raw_parts_mut(out_unload_ptr, used_count as usize) };
        for &key in used_keys {
            let cx = (key >> 32) as i32;
            let cz = key as i32;
            let dx = (cx as i64) - (center_x as i64);
            let dz = (cz as i64) - (center_z as i64);
            if dx < -grid_half_i64
                || dx > grid_half_i64
                || dz < -grid_half_i64
                || dz > grid_half_i64
            {
                out_unload[unload_len] = key;
                unload_len += 1;
            } else {
                let cell = (((dz as i32 + grid_half) as usize) * stride)
                    + ((dx as i32 + grid_half) as usize);
                let mask = 1u64 << (cell & 63);
                if (in_view_bits[cell >> 6] & mask) == 0 {
                    in_view_bits[cell >> 6] |= mask;
                    out_unload[unload_len] = key;
                    unload_len += 1;
                }
            }
        }
    }

    unsafe {
        *out_counts2_ptr = total_load as i32;
        *out_counts2_ptr.add(1) = unload_len as i32;
    }
    0
}
}

ffi_export! { -1;
/// Zero-copy bit-array palette-mask verifier across any section cuboid `[x0..=x1] × [y0..=y1] × [z0..=z1]`
/// (`0 <= x0 <= x1 <= 15`, etc.) for `BlockEntityBeacon.calculatePowerLevel()` (horizontal pyramid layers)
/// and `BlockEntityBeacon.hasSkyAccess()` (contiguous vertical subchunk columns).
///
/// Returns `1` if every cell in the cuboid has palette slot `< 64` and `((allowed_mask64 >> slot) & 1) != 0`,
/// `0` on the first mismatching cell, `-1` on invalid arguments, or `-3` if any cell slot is `>= 64` or
/// `src_words` is truncated.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_chunk_check_palette_mask_box(
    src_words_ptr: *const u32,
    src_words_len: i32,
    src_bits: i32,
    is_pow2: i32,
    allowed_mask64: u64,
    x0: i32,
    y0: i32,
    z0: i32,
    x1: i32,
    y1: i32,
    z1: i32,
) -> i32 {
    if src_words_ptr.is_null()
        || src_words_len <= 0
        || src_bits <= 0
        || src_bits > 16
        || x0 < 0
        || y0 < 0
        || z0 < 0
        || x1 > 15
        || y1 > 15
        || z1 > 15
        || x0 > x1
        || y0 > y1
        || z0 > z1
    {
        return -1;
    }
    let words = unsafe { std::slice::from_raw_parts(src_words_ptr, src_words_len as usize) };
    let bits = src_bits as u32;
    let mask = ((1u64 << bits) - 1) as u32;

    if is_pow2 != 0 && bits.is_power_of_two() {
        let bits_log2 = bits.trailing_zeros();
        let max_cell = ((x1 as usize) << 8) | ((z1 as usize) << 4) | (y1 as usize);
        if ((max_cell << bits_log2) >> 5) >= words.len() {
            return -3;
        }
        if bits == 1 {
            let allow = allowed_mask64 & 3;
            if allow == 0 {
                return 0;
            }
            if allow == 3 {
                return 1;
            }
            let y_mask = (((2u32 << (y1 as u32)) - (1u32 << (y0 as u32))) & 0xFFFF) as u32;
            let expect_ones = if allow == 2 { y_mask } else { 0 };
            for x in x0..=x1 {
                let x_base = (x as usize) << 8;
                for z in z0..=z1 {
                    let xz = x_base | ((z as usize) << 4);
                    let col16 = ((unsafe { *words.get_unchecked(xz >> 5) } >> (xz & 16)) & 0xFFFF)
                        & y_mask;
                    if col16 != expect_ones {
                        return 0;
                    }
                }
            }
            return 1;
        }

        let epw = 32usize >> bits_log2;
        for x in x0..=x1 {
            let x_base = (x as usize) << 8;
            for z in z0..=z1 {
                let start_cell = x_base | ((z as usize) << 4) | (y0 as usize);
                let bit_idx = start_cell << bits_log2;
                let mut w_idx = bit_idx >> 5;
                let slot0 = (bit_idx & 31) >> bits_log2;
                let mut word =
                    unsafe { *words.get_unchecked(w_idx) } >> ((slot0 as u32) << bits_log2);
                let mut rem_in_word = epw - slot0;
                let mut y = y0;
                loop {
                    let local = word & mask;
                    if local >= 64 {
                        return -3;
                    }
                    if ((allowed_mask64 >> local) & 1) == 0 {
                        return 0;
                    }
                    if y == y1 {
                        break;
                    }
                    y += 1;
                    rem_in_word -= 1;
                    if rem_in_word == 0 {
                        w_idx += 1;
                        word = unsafe { *words.get_unchecked(w_idx) };
                        rem_in_word = epw;
                    } else {
                        word >>= bits;
                    }
                }
            }
        }
        return 1;
    }

    let epw = (32 / bits) as usize;
    if epw == 0 {
        return -1;
    }
    let max_cell = ((x1 as usize) << 8) | ((z1 as usize) << 4) | (y1 as usize);
    if (max_cell / epw) >= words.len() {
        return -3;
    }
    for x in x0..=x1 {
        let x_base = (x as usize) << 8;
        for z in z0..=z1 {
            let start_cell = (x_base | ((z as usize) << 4) | (y0 as usize)) as u32;
            let (w0, s0) = match bits {
                3 => ((start_cell / 10) as usize, (start_cell % 10) as usize),
                5 => ((start_cell / 6) as usize, (start_cell % 6) as usize),
                6 => ((start_cell / 5) as usize, (start_cell % 5) as usize),
                _ => ((start_cell as usize) / epw, (start_cell as usize) % epw),
            };
            let mut w_idx = w0;
            let mut word = unsafe { *words.get_unchecked(w_idx) } >> ((s0 as u32) * bits);
            let mut rem_in_word = epw - s0;
            let mut y = y0;
            loop {
                let local = word & mask;
                if local >= 64 {
                    return -3;
                }
                if ((allowed_mask64 >> local) & 1) == 0 {
                    return 0;
                }
                if y == y1 {
                    break;
                }
                y += 1;
                rem_in_word -= 1;
                if rem_in_word == 0 {
                    w_idx += 1;
                    word = unsafe { *words.get_unchecked(w_idx) };
                    rem_in_word = epw;
                } else {
                    word >>= bits;
                }
            }
        }
    }
    1
}
}

#[cfg(test)]
mod tests {
    use super::*;

    fn reference_write_section(src_words: &[u32], src_bits: u32, net_ids: &[i32], air: i32) -> Vec<u8> {
        let epw = (32 / src_bits) as usize;
        let mask = ((1u64 << src_bits) - 1) as u32;
        let mut net_pal = vec![air];
        let mut net_idx = vec![-1i32; net_ids.len()];
        for cell in 0..4096usize {
            let local = ((src_words[cell / epw] >> ((cell % epw) as u32 * src_bits)) & mask) as usize;
            if net_idx[local] < 0 {
                let nid = net_ids[local];
                let slot = net_pal.iter().position(|&x| x == nid).unwrap_or_else(|| {
                    net_pal.push(nid);
                    net_pal.len() - 1
                });
                net_idx[local] = slot as i32;
            }
        }
        let (dst_bits, dst_entries, out_words) = select_network_version(net_pal.len());
        let mut out = vec![0u8; 1 + out_words * 4 + (net_pal.len() + 2) * 5];
        out[0] = (dst_bits << 1) | 1;
        let mut pos = 1usize;
        let mut c = 0usize;
        for _ in 0..out_words {
            let mut ow = 0u32;
            let limit = 4096usize.min(c + dst_entries);
            let mut sh = 0u32;
            while c < limit {
                let local = ((src_words[c / epw] >> ((c % epw) as u32 * src_bits)) & mask) as usize;
                ow |= (net_idx[local] as u32) << sh;
                sh += dst_bits as u32;
                c += 1;
            }
            out[pos..pos + 4].copy_from_slice(&ow.to_le_bytes());
            pos += 4;
        }
        assert!(put_zigzag_varint(&mut out, &mut pos, net_pal.len() as i32));
        for &id in &net_pal {
            assert!(put_zigzag_varint(&mut out, &mut pos, id));
        }
        out.truncate(pos);
        out
    }

    #[test]
    fn repack_all_specialized_widths_exact_and_padding_safe() {
        // Test 1->2, 4->2, 3->3, 5->5, 6->6, 8->8 (including pal_len=256 with slot 255 and unused palette slots)
        for &(src_bits, pal_len, used_distinct) in &[
            (1u32, 2usize, 2usize),
            (1, 1, 1),
            (4, 14, 3), // 4->2 shrink with unused palette slots (remaining > 0 -> Pass 1 word-skip active)
            (3, 7, 7),
            (3, 8, 5),  // 3->3 with unused slots + garbage input padding bits
            (5, 29, 25),
            (6, 60, 50),
            (8, 200, 180),
            (8, 256, 256),
        ] {
            let epw = (32 / src_bits) as usize;
            let word_count = SECTION_SIZE.div_ceil(epw);
            let mut src = vec![0u32; word_count];
            for cell in 0..SECTION_SIZE {
                // Include long runs of identical words (cell < 512) to exercise Pass 1 prev_full_word skip
                let local = if cell < 512 {
                    (cell / 64) % used_distinct
                } else {
                    (cell * 7 + 3) % used_distinct
                };
                src[cell / epw] |= (local as u32) << ((cell % epw) as u32 * src_bits);
            }
            // Inject non-zero garbage into unused upper padding bits of PaddedBitArray words (V3, V5, V6)
            if (32 % src_bits) != 0 {
                let valid_bits = (epw as u32) * src_bits;
                let pad_mask = !((1u32 << valid_bits) - 1);
                for w in &mut src {
                    *w |= pad_mask;
                }
            }
            if SECTION_SIZE % epw != 0 {
                let tail_bits = ((SECTION_SIZE % epw) as u32) * src_bits;
                let tail_pad = !((1u32 << tail_bits) - 1);
                *src.last_mut().unwrap() |= tail_pad;
            }

            let mut net_ids = Vec::with_capacity(pal_len);
            for p in 0..pal_len {
                // Ensure index 0 is air for 256-state test so net_pal_size stays 256 (V8)
                net_ids.push(if p == 0 { 0 } else { 1000 + p as i32 });
            }
            let expected = reference_write_section(&src, src_bits, &net_ids, 0);
            let mut actual = vec![0u8; 16384];
            let written = unsafe {
                nukkit_chunk_write_network_section(
                    src.as_ptr(),
                    src.len() as i32,
                    src_bits as i32,
                    net_ids.as_ptr(),
                    net_ids.len() as i32,
                    0,
                    actual.as_mut_ptr(),
                    actual.len() as i32,
                )
            };
            assert_eq!(written as usize, expected.len(), "len mismatch bits={src_bits} pal={pal_len}");
            assert_eq!(&actual[..written as usize], expected.as_slice(), "bytes mismatch bits={src_bits} pal={pal_len}");

            // Corrupt cell in last valid cell when pal_len < 2^src_bits must return -3
            if pal_len < (1usize << src_bits) {
                let mut bad_src = src.clone();
                let last_cell = SECTION_SIZE - 1;
                let sh = (last_cell % epw) as u32 * src_bits;
                let m = ((1u64 << src_bits) - 1) as u32;
                bad_src[last_cell / epw] = (bad_src[last_cell / epw] & !(m << sh)) | ((pal_len as u32) << sh);
                let rc = unsafe {
                    nukkit_chunk_write_network_section(
                        bad_src.as_ptr(),
                        bad_src.len() as i32,
                        src_bits as i32,
                        net_ids.as_ptr(),
                        net_ids.len() as i32,
                        0,
                        actual.as_mut_ptr(),
                        actual.len() as i32,
                    )
                };
                assert_eq!(rc, -3, "expected -3 on corrupt cell for bits={src_bits} pal={pal_len}");
            }
        }
        // Regression for `StateBlockStorage.createFilled(solid)`: V1 section with palette `[air, solid]`
        // and all 128 words = 0xFFFF_FFFF (unused slot 0 has `net_index[0] == -1`).
        let v1_all_ones = vec![0xFFFF_FFFFu32; 128];
        let v1_ids = [0i32, 777i32];
        let expected_v1_ones = reference_write_section(&v1_all_ones, 1, &v1_ids, 0);
        let mut actual_v1_ones = vec![0u8; 2048];
        let w_v1 = unsafe {
            nukkit_chunk_write_network_section(
                v1_all_ones.as_ptr(),
                128,
                1,
                v1_ids.as_ptr(),
                2,
                0,
                actual_v1_ones.as_mut_ptr(),
                actual_v1_ones.len() as i32,
            )
        };
        assert_eq!(w_v1 as usize, expected_v1_ones.len());
        assert_eq!(&actual_v1_ones[..w_v1 as usize], expected_v1_ones.as_slice());
    }

    #[test]
    fn cuboid_streaming_matches_all_bit_widths() {
        for &(bits, is_pow2) in &[
            (1u32, 1i32), (2, 1), (3, 0), (4, 1), (5, 0), (6, 0), (8, 1), (16, 1),
        ] {
            let epw = (32 / bits) as usize;
            let word_count = SECTION_SIZE.div_ceil(epw);
            let max_states = (1usize << bits).min(300);
            // Test both full palette (`pal_len == 2^bits`) and partial palette (`pal_len < 2^bits`).
            let pal_candidates: &[usize] = if max_states > 1 {
                &[max_states, (max_states - 1).max(1)]
            } else {
                &[1]
            };
            for &pal_len in pal_candidates {
                let mut src = vec![0u32; word_count];
                for cell in 0..SECTION_SIZE {
                    let local = (cell * 13 + 5) % pal_len;
                    src[cell / epw] |= (local as u32) << ((cell % epw) as u32 * bits);
                }
                let pairs: Vec<i64> = (0..pal_len).map(|p| ((p as i64 + 1) << 32) | (p as i64 & 15)).collect();

                // Test both partial sub-column (2..7, 1..15, 3..9) and full Y-column (0..15, 0..15, 0..15) with base offset.
                for &(x0, y0, z0, x1, y1, z1, base) in &[
                    (2, 1, 3, 7, 15, 9, 0),
                    (0, 0, 0, 15, 15, 15, 17),
                    (3, 0, 4, 11, 15, 12, 5),
                ] {
                    let sy = (y1 - y0 + 1) as usize;
                    let sz = (z1 - z0 + 1) as usize;
                    let sx = (x1 - x0 + 1) as usize;
                    let stride_z = (sy + 1) as i32;
                    let stride_x = (sz * (sy + 1) + 2) as i32;
                    let total_out = (base as usize) + sx * (stride_x as usize) + 8;
                    let mut out = vec![-99i64; total_out];
                    let rc = unsafe {
                        nukkit_chunk_fill_pairs_cuboid(
                            src.as_ptr(), src.len() as i32, bits as i32, is_pow2,
                            pairs.as_ptr(), pairs.len() as i32,
                            x0, y0, z0, x1, y1, z1,
                            out.as_mut_ptr(), out.len() as i32, base, stride_x, stride_z,
                        )
                    };
                    assert_eq!(rc, 0, "bits={bits} pal_len={pal_len} box=({x0},{y0},{z0})..({x1},{y1},{z1})");
                    for x in x0..=x1 {
                        for z in z0..=z1 {
                            for y in y0..=y1 {
                                let cell = ((x as usize) << 8) | ((z as usize) << 4) | (y as usize);
                                let expected_local = (cell * 13 + 5) % pal_len;
                                let out_idx = (base + (x - x0) * stride_x + (z - z0) * stride_z + (y - y0)) as usize;
                                assert_eq!(out[out_idx], pairs[expected_local]);
                            }
                        }
                    }
                }

                // Corrupt cell index >= pal_len must return -3 on both full-column and sub-column paths.
                if pal_len < (1usize << bits) {
                    let mut bad = src.clone();
                    let bad_cell = (5usize << 8) | (5usize << 4) | 7usize;
                    let sh = (bad_cell % epw) as u32 * bits;
                    let m = ((1u64 << bits) - 1) as u32;
                    bad[bad_cell / epw] = (bad[bad_cell / epw] & !(m << sh)) | ((pal_len as u32) << sh);
                    let mut out = vec![0i64; 4096];
                    for &(y0, y1) in &[(0, 15), (2, 12)] {
                        let rc = unsafe {
                            nukkit_chunk_fill_pairs_cuboid(
                                bad.as_ptr(), bad.len() as i32, bits as i32, is_pow2,
                                pairs.as_ptr(), pairs.len() as i32,
                                0, y0, 0, 15, y1, 15,
                                out.as_mut_ptr(), out.len() as i32, 0, 256, 16,
                            )
                        };
                        assert_eq!(rc, -3, "expected -3 on corrupt cell bits={bits} y={y0}..{y1}");
                    }
                }
            }
        }
        // Negative stride or undersized output array must return -1 without UB.
        let src = [0u32; 128];
        let pairs = [42i64; 2];
        let mut small_out = [0i64; 10];
        let rc_small = unsafe {
            nukkit_chunk_fill_pairs_cuboid(
                src.as_ptr(), 128, 1, 1, pairs.as_ptr(), 2,
                0, 0, 0, 15, 15, 15, small_out.as_mut_ptr(), 10, 0, 256, 16,
            )
        };
        assert_eq!(rc_small, -1);
        let rc_neg_stride = unsafe {
            nukkit_chunk_fill_pairs_cuboid(
                src.as_ptr(), 128, 1, 1, pairs.as_ptr(), 2,
                0, 0, 0, 1, 1, 1, small_out.as_mut_ptr(), 10, 0, -1, 2,
            )
        };
        assert_eq!(rc_neg_stride, -1);
    }

    #[test]
    fn repack_network_section_exact() {
        // 4-bit source array with 4 distinct states (local 0=stone, 1=air, 2=dirt, 3=stone alias)
        let mut src = vec![0u32; 512];
        for i in 0..4096 {
            let local = (i % 4) as u32;
            let w = i / 8;
            let s = (i % 8) * 4;
            src[w] |= local << s;
        }
        let net_ids = [100i32, 0i32, 200i32, 100i32]; // local 3 aliases local 0 (stone=100)
        let mut out = vec![0u8; 4096];
        let written = unsafe {
            nukkit_chunk_write_network_section(
                src.as_ptr(),
                src.len() as i32,
                4,
                net_ids.as_ptr(),
                net_ids.len() as i32,
                0,
                out.as_mut_ptr(),
                out.len() as i32,
            )
        };
        assert!(written > 0);
        // Only 3 distinct net IDs (0=air, 100=stone, 200=dirt) -> V2 (2 bits, 256 words = 1024 bytes)
        assert_eq!(out[0], (2 << 1) | 1);
        // Cell 0=stone(slot 1), cell 1=air(slot 0), cell 2=dirt(slot 2), cell 3=stone(slot 1)
        let w0 = u32::from_le_bytes([out[1], out[2], out[3], out[4]]);
        let expected_pattern = (1u32) | (0u32 << 2) | (2u32 << 4) | (1u32 << 6);
        assert_eq!(w0 & 0xFF, expected_pattern);
    }

    #[test]
    fn repack_2bit_simd_exact_and_bounds() {
        let mut src = vec![0u32; 256];
        for i in 0..4096 {
            let local = (i % 3) as u32;
            src[i / 16] |= local << ((i % 16) * 2);
        }
        let net_ids = [55i32, 0i32, 77i32]; // local 0->slot1, 1->slot0(air), 2->slot2
        let mut out = vec![0u8; 2048];
        let written = unsafe {
            nukkit_chunk_write_network_section(
                src.as_ptr(),
                src.len() as i32,
                2,
                net_ids.as_ptr(),
                net_ids.len() as i32,
                0,
                out.as_mut_ptr(),
                out.len() as i32,
            )
        };
        assert!(written > 1025);
        assert_eq!(out[0], (2 << 1) | 1);
        let w0 = u32::from_le_bytes([out[1], out[2], out[3], out[4]]);
        // Cells 0..3: local 0,1,2,0 -> slots 1,0,2,1
        assert_eq!(w0 & 0xFF, 1 | (0 << 2) | (2 << 4) | (1 << 6));
        // Corrupt local index 3 when pal_len=3 must fail with -3
        src[255] |= 3u32 << 30;
        let bad = unsafe {
            nukkit_chunk_write_network_section(
                src.as_ptr(),
                src.len() as i32,
                2,
                net_ids.as_ptr(),
                net_ids.len() as i32,
                0,
                out.as_mut_ptr(),
                out.len() as i32,
            )
        };
        assert_eq!(bad, -3);
    }

    #[test]
    fn repack_words_all_width_pairs_exact_and_padding_clean() {
        let widths = [1i32, 2, 3, 4, 5, 6, 8, 16];
        for &sb in &widths {
            let (_, se, sw_len) = valid_section_width(sb).unwrap();
            let max_v = ((1u32 << (sb as u32)) - 1).min(300);
            let mut cells = vec![0u32; SECTION_SIZE];
            let mut src = vec![0u32; sw_len];
            for (i, c) in cells.iter_mut().enumerate() {
                let v = ((i * 37 + 11) as u32) % (max_v + 1);
                *c = v;
                src[i / se] |= v << (((i % se) as u32) * (sb as u32));
            }
            // Inject garbage into upper padding bits and tail bits of `src`
            if 32 % (sb as u32) != 0 {
                let pad = !((1u32 << ((se as u32) * (sb as u32))) - 1);
                for w in &mut src {
                    *w |= pad;
                }
            }
            if SECTION_SIZE % se != 0 {
                let tail_bits = ((SECTION_SIZE % se) as u32) * (sb as u32);
                *src.last_mut().unwrap() |= !((1u32 << tail_bits) - 1);
            }

            for &db in &widths {
                let (_, de, dw_len) = valid_section_width(db).unwrap();
                let mut dst = vec![0xDEAD_BEEFu32; dw_len];
                let rc = unsafe {
                    nukkit_chunk_repack_words(
                        src.as_ptr(),
                        src.len() as i32,
                        sb,
                        dst.as_mut_ptr(),
                        dst.len() as i32,
                        db,
                    )
                };
                if db < sb && cells.iter().any(|&v| v >= (1u32 << (db as u32))) {
                    assert_eq!(rc, -3, "expected -3 narrowing {sb}->{db}");
                    continue;
                }
                assert_eq!(rc, 0, "repack {sb}->{db} failed");
                let mut expected = vec![0u32; dw_len];
                for (i, &v) in cells.iter().enumerate() {
                    expected[i / de] |= v << (((i % de) as u32) * (db as u32));
                }
                assert_eq!(dst, expected, "word mismatch {sb}->{db}");
            }
        }
    }

    #[test]
    fn compact_section_preserves_index0_first_use_equivalences_and_4097_cap() {
        for &(src_bits, pal_len, used_distinct) in &[
            (4i32, 16usize, 2usize),   // 4->2 shrink with unused entry 0 + duplicate equivalences
            (8, 200, 12),              // 8->4 shrink
            (16, 1024, 30),            // 16->5 shrink
            (16, 5000, 4096),          // 4096 distinct non-zero cells + unused entry 0 => 4097 new palette!
        ] {
            let (_, se, sw_len) = valid_section_width(src_bits).unwrap();
            let mut src = vec![0u32; sw_len];
            let mut cells = vec![0usize; SECTION_SIZE];
            for i in 0..SECTION_SIZE {
                // Keep index 0 unused to verify entry 0 always survives at slot 0!
                let local = if used_distinct == 4096 {
                    i + 1
                } else {
                    1 + ((SECTION_SIZE - 1 - i) % used_distinct)
                };
                cells[i] = local;
                src[i / se] |= (local as u32) << (((i % se) as u32) * (src_bits as u32));
            }
            let mut equiv: Vec<i32> = (0..pal_len as i32).collect();
            if used_distinct < 4096 && pal_len > 4 {
                // Make index 3 equivalent to index 1
                equiv[3] = 1;
            }
            let mut dst_words = vec![0u32; 2048];
            let mut dst_order = vec![-1i32; 4097];
            let new_len = unsafe {
                nukkit_chunk_compact_section(
                    src.as_ptr(),
                    src.len() as i32,
                    src_bits,
                    equiv.as_ptr(),
                    pal_len as i32,
                    dst_words.as_mut_ptr(),
                    dst_words.len() as i32,
                    dst_order.as_mut_ptr(),
                    dst_order.len() as i32,
                )
            };
            assert!(new_len >= 2, "new_len={new_len}");
            if used_distinct == 4096 {
                assert_eq!(new_len, 4097);
            }
            assert_eq!(dst_order[0], 0);

            // Reference Java compaction verification
            let mut ref_order: Vec<i32> = vec![0];
            let mut canon_map = std::collections::HashMap::new();
            canon_map.insert(equiv[0], 0usize);
            let mut ref_cells = vec![0usize; SECTION_SIZE];
            for (i, &old_idx) in cells.iter().enumerate() {
                let c = equiv[old_idx];
                let slot = *canon_map.entry(c).or_insert_with(|| {
                    let s = ref_order.len();
                    ref_order.push(old_idx as i32);
                    s
                });
                ref_cells[i] = slot;
            }
            assert_eq!(new_len as usize, ref_order.len());
            assert_eq!(&dst_order[..new_len as usize], ref_order.as_slice());

            let (db, de, dw_len) = select_network_version(new_len as usize);
            let mut ref_words = vec![0u32; dw_len];
            for (i, &slot) in ref_cells.iter().enumerate() {
                ref_words[i / de] |= (slot as u32) << (((i % de) as u32) * (db as u32));
            }
            assert_eq!(&dst_words[..dw_len], ref_words.as_slice());
        }
    }

    #[test]
    fn skylight_handles_extreme_column_heights() {
        for (height, bottom, expected) in [
            (i32::MIN, 16, 0xff),
            (i32::MIN, i32::MAX, 0xff),
            (i32::MAX, i32::MIN, 0x77),
        ] {
            let mut sky = [0u8; 2048];
            let mut light = [7; 256];
            let mut decrease = [0; 256];
            let mut zero = [i32::MIN; 256];
            let status = unsafe {
                nukkit_chunk_populate_skylight(
                    std::ptr::null(), 0, 0, 0, 0, 0, &0u8, 1,
                    [height; 256].as_ptr(), bottom, 0, 15, light.as_mut_ptr(),
                    decrease.as_mut_ptr(), zero.as_mut_ptr(), sky.as_mut_ptr(),
                )
            };
            assert_eq!(status, 2);
            assert_eq!(sky, [expected; 2048]);
        }
    }

    #[test]
    fn seed_blocklight_and_populate_skylight_exact_parity() {
        // 1. Block-light FIFO order (`x -> z -> y`) + existing blocklight > 1 retention
        let mut words4 = vec![0u32; 512];
        // Place torch (local 1, emission 14) at (x=2, y=5, z=3) and dim block (local 2, emission 1) at (x=1, y=4, z=2)
        let c_torch = (2usize << 8) | (3 << 4) | 5;
        let c_dim = (1usize << 8) | (2 << 4) | 4;
        words4[c_torch / 8] |= 1u32 << ((c_torch % 8) * 4);
        words4[c_dim / 8] |= 2u32 << ((c_dim % 8) * 4);

        let pal_em = [0u8, 14, 1];
        let mut bl = [0u8; 2048];
        // Existing blocklight = 9 at (x=0, y=7, z=1), and existing blocklight = 12 at c_dim (overwritten by emission 1 -> NOT queued!)
        write_sky_nibble(&mut bl, 0, 7, 1, 9);
        write_sky_nibble(&mut bl, 1, 4, 2, 12);

        let mut queue = vec![0i32; 4096];
        let mut meta = [0i32; 2];
        let rc = unsafe {
            nukkit_chunk_seed_blocklight(
                words4.as_ptr(),
                words4.len() as i32,
                4,
                -1,
                pal_em.as_ptr(),
                3,
                0,
                15,
                64,
                1,
                bl.as_mut_ptr(),
                queue.as_mut_ptr(),
                meta.as_mut_ptr(),
            )
        };
        assert_eq!(rc, 0);
        assert_eq!(meta[1], 1); // modified
        // Expected FIFO: (x=0, z=1, y=7) first, then (x=2, z=3, y=5); c_dim overwritten to 1 so excluded!
        assert_eq!(meta[0], 2);
        assert_eq!(queue[0], ((64 + 7) << 8) | (1 << 4) | 0);
        assert_eq!(queue[1], ((64 + 5) << 8) | (3 << 4) | 2);

        // 2. Sky-light cumulative attenuation `15, 14, 12, 9, 5, 0` and opaque block transition across sections
        // Column (0,0): top = 18, leaves (atten=1) at y=18..13 -> 18:15, 17:14, 16:12 | 15:9, 14:5, 13:0 (zero_top=13)
        // Column (1,0): top = 16, stone (atten=255) at y=16 -> 16:15 | 15:0 (zero_top=15)
        let mut top = [-64i32; 256];
        top[0] = 18;
        top[1] = 16;
        let mut nl = [15i32; 256];
        let mut nd = [0i32; 256];
        let mut zt = [i32::MIN; 256];
        let atten = [0u8, 1u8, 255u8]; // 0=air, 1=leaves(1), 2=stone(opaque)

        let mut sec1_words = vec![0u32; 256]; // 2-bit
        for ly in 0..=2usize {
            let c = (0 << 8) | (0 << 4) | ly; // col (0,0) y=16,17,18 -> leaves(1)
            sec1_words[c / 16] |= 1u32 << ((c % 16) * 2);
        }
        let c_stone = (1usize << 8) | (0 << 4) | 0; // col (1,0) y=16 -> stone(2)
        sec1_words[c_stone / 16] |= 2u32 << ((c_stone % 16) * 2);

        let mut sec0_words = vec![0u32; 256];
        for ly in 13..=15usize {
            let c = (0 << 8) | (0 << 4) | ly; // col (0,0) y=13..15 -> leaves(1)
            sec0_words[c / 16] |= 1u32 << ((c % 16) * 2);
        }

        let mut sky1 = [0xFFu8; 2048];
        let st1 = unsafe {
            nukkit_chunk_populate_skylight(
                sec1_words.as_ptr(),
                256,
                2,
                -1,
                1,
                0,
                atten.as_ptr(),
                3,
                top.as_ptr(),
                16,
                0,
                15,
                nl.as_mut_ptr(),
                nd.as_mut_ptr(),
                zt.as_mut_ptr(),
                sky1.as_mut_ptr(),
            )
        };
        assert!(st1 >= 0);

        let mut sky0 = [0xFFu8; 2048];
        let st0 = unsafe {
            nukkit_chunk_populate_skylight(
                sec0_words.as_ptr(),
                256,
                2,
                -1,
                1,
                0,
                atten.as_ptr(),
                3,
                top.as_ptr(),
                0,
                0,
                15,
                nl.as_mut_ptr(),
                nd.as_mut_ptr(),
                zt.as_mut_ptr(),
                sky0.as_mut_ptr(),
            )
        };
        assert!(st0 >= 0);

        let read_nib = |arr: &[u8; 2048], x: usize, ly: usize, z: usize| -> u8 {
            let b = arr[(ly << 7) | (z << 3) | (x >> 1)];
            if (x & 1) == 0 { b & 0x0F } else { b >> 4 }
        };
        assert_eq!(read_nib(&sky1, 0, 2, 0), 15);
        assert_eq!(read_nib(&sky1, 0, 1, 0), 14);
        assert_eq!(read_nib(&sky1, 0, 0, 0), 12);
        assert_eq!(read_nib(&sky0, 0, 15, 0), 9);
        assert_eq!(read_nib(&sky0, 0, 14, 0), 5);
        assert_eq!(zt[0], 13);

        assert_eq!(read_nib(&sky1, 1, 0, 0), 15); // opaque block itself receives 15
        assert_eq!(zt[1], 15);                    // darkness begins at y=15 immediately below!

        // 3. Empty section underneath 1 layer of leaves uses AIR light filter (`pal_atten[0] = 1`): 15, 14, 12, 9, 5, 0
        let mut top_e = [-64i32; 256];
        top_e[0] = 80;
        let mut nl_e = [15i32; 256];
        let mut nd_e = [0i32; 256];
        let mut zt_e = [i32::MIN; 256];
        let mut sec5_words = vec![0u32; 256];
        sec5_words[0] = 1; // (0,0) ly=0 (y=80) -> leaves(1)
        let mut sky5 = [0xFFu8; 2048];
        let mut sky4_empty = [0xFFu8; 2048];
        let air_atten = [1u8]; // Nukkit Block.getBlockLightFilter(AIR) == 1
        assert!(unsafe {
            nukkit_chunk_populate_skylight(
                sec5_words.as_ptr(), 256, 2, -1, 1, 0, atten.as_ptr(), 3,
                top_e.as_ptr(), 80, 0, 15, nl_e.as_mut_ptr(), nd_e.as_mut_ptr(), zt_e.as_mut_ptr(), sky5.as_mut_ptr(),
            )
        } >= 0);
        let st_empty = unsafe {
            nukkit_chunk_populate_skylight(
                std::ptr::null(), 0, 0, 0, 1, 1, air_atten.as_ptr(), 1,
                top_e.as_ptr(), 64, 0, 15, nl_e.as_mut_ptr(), nd_e.as_mut_ptr(), zt_e.as_mut_ptr(), sky4_empty.as_mut_ptr(),
            )
        };
        assert_eq!(st_empty & 1, 1);
        assert_eq!(read_nib(&sky5, 0, 0, 0), 15);
        assert_eq!(read_nib(&sky4_empty, 0, 15, 0), 14);
        assert_eq!(read_nib(&sky4_empty, 0, 14, 0), 12);
        assert_eq!(read_nib(&sky4_empty, 0, 13, 0), 9);
        assert_eq!(read_nib(&sky4_empty, 0, 12, 0), 5);
        assert_eq!(zt_e[0], 75);

        // 4. Negative declared word/order lengths must return -1
        let mut dummy_w = [0u32; 2048];
        let mut dummy_o = [0i32; 16];
        let eq = [0i32, 1];
        assert_eq!(unsafe {
            nukkit_chunk_compact_section(words4.as_ptr(), -1, 4, eq.as_ptr(), 2, dummy_w.as_mut_ptr(), 2048, dummy_o.as_mut_ptr(), 16)
        }, -1);
        assert_eq!(unsafe {
            nukkit_chunk_compact_section(words4.as_ptr(), 512, 4, eq.as_ptr(), 2, dummy_w.as_mut_ptr(), 2048, dummy_o.as_mut_ptr(), -1)
        }, -1);
        assert_eq!(unsafe {
            nukkit_chunk_seed_blocklight(words4.as_ptr(), -1, 4, -1, pal_em.as_ptr(), 3, 0, 15, 0, 0, bl.as_mut_ptr(), queue.as_mut_ptr(), meta.as_mut_ptr())
        }, -1);
        assert_eq!(unsafe {
            nukkit_chunk_populate_skylight(sec1_words.as_ptr(), -1, 2, -1, 1, 0, atten.as_ptr(), 3, top.as_ptr(), 0, 0, 15, nl.as_mut_ptr(), nd.as_mut_ptr(), zt.as_mut_ptr(), sky1.as_mut_ptr())
        }, -1);
    }

    #[test]
    fn heightmap_section_scan_and_whole_chunk_blocklight_bfs_parity() {
        // 1. Heightmap scan across V1, V2, V4, V3(padded), and V0(singleton) with partial lo_y..hi_y
        for &bits in &[1i32, 2, 3, 4, 5, 6, 8, 16] {
            let (_, epw, nw) = valid_section_width(bits).unwrap();
            let mut words = vec![0u32; nw];
            let pal_non_air = [0u8, 1u8]; // slot 0 = AIR, slot 1 = STONE
            // Place non-air at (x=3, z=5, ly=11) and (x=15, z=15, ly=14)
            for &(x, z, ly) in &[(3usize, 5usize, 11usize), (15, 15, 14)] {
                let cell = (x << 8) | (z << 4) | ly;
                words[cell / epw] |= 1u32 << (((cell % epw) as u32) * (bits as u32));
            }
            let mut unresolved = [u64::MAX; 4];
            let mut heights = [-64i32; 256];
            // Clamp hi_y = 13 so (15,15,14) is above hi_y and ignored!
            let rem = unsafe {
                nukkit_chunk_scan_heightmap_section(
                    words.as_ptr(),
                    nw as i32,
                    bits,
                    -1,
                    pal_non_air.as_ptr(),
                    2,
                    64,
                    0,
                    13,
                    unresolved.as_mut_ptr(),
                    heights.as_mut_ptr(),
                )
            };
            assert_eq!(rem, 255, "bits={bits}");
            assert_eq!(heights[(5 << 4) | 3], 64 + 11 + 1, "bits={bits}");
            assert_eq!(heights[(15 << 4) | 15], -64, "bits={bits}");
        }

        // 2. Whole-chunk 3D blocklight BFS across 3 sections:
        //    sec 0 (Y=0..15): V4 section with torch (emitted=14, step=1) at (4, 15, 4) and opaque wall (emitted=0, step=15) at (5, 15, 4)
        //    sec 1 (Y=16..31): EMPTY section (pure AIR, step=1) — light must cross upward into sec 1!
        //    sec 2 (Y=32..47): dark V2 section — untouched by torch at Y=15 (max reach Y=15+13=28 < 32), must remain un-modified!
        let mut sec0_words = vec![0u32; 512];
        let set4 = |w: &mut [u32], x: usize, ly: usize, z: usize, v: u32| {
            let c = (x << 8) | (z << 4) | ly;
            w[c / 8] |= v << ((c % 8) * 4);
        };
        set4(&mut sec0_words, 4, 15, 4, 1); // torch
        set4(&mut sec0_words, 5, 15, 4, 2); // stone wall blocking +X
        let sec2_words = vec![0u32; 256];
        let mut all_words = Vec::new();
        all_words.extend_from_slice(&sec0_words);
        let sec2_w_off = all_words.len() as i32;
        all_words.extend_from_slice(&sec2_words);

        // Palette packed: (emitted & 0x0F) | (step << 4)
        let all_pal: [u8; 4] = [
            (1 << 4) | 0,  // 0: AIR (emitted=0, step=1)
            (1 << 4) | 14, // 1: TORCH (emitted=14, step=1)
            (15 << 4) | 0, // 2: STONE (emitted=0, step=15)
            (1 << 4) | 0,  // 3: sec2 AIR
        ];
        let flags_full = (15 << 12) | (0 << 8);
        let sec_meta: [i32; 21] = [
            // sec 0: needs seed, existing bright nibble at (4,15,4)=15 must be OVERWRITTEN to 14!
            flags_full | SEC_FLAG_NEEDS_SEED | SEC_FLAG_HAS_EXISTING_BL,
            0,
            512,
            4,
            -1,
            0,
            3,
            // sec 1: empty section
            flags_full | SEC_FLAG_EMPTY,
            0,
            0,
            0,
            0,
            0,
            0,
            // sec 2: dark V2 section
            flags_full,
            sec2_w_off,
            256,
            2,
            -1,
            3,
            1,
        ];
        let mut bl_io = vec![0u8; 3 * 2048];
        // Pre-seed brighter stale light 15 at torch cell (4, 15, 4) to prove positive emission overwrites it to 14
        write_bl_nibble(&mut bl_io, 0, 4, 15, 4, 15);

        let mask = unsafe {
            nukkit_chunk_populate_blocklight(
                3,
                sec_meta.as_ptr(),
                all_words.as_ptr(),
                all_words.len() as i32,
                all_pal.as_ptr(),
                all_pal.len() as i32,
                1,
                bl_io.as_mut_ptr(),
                bl_io.len() as i32,
            )
        };
        assert_eq!(mask, 0b011, "sections 0 and 1 modified, section 2 untouched");
        assert_eq!(read_bl_nibble(&bl_io, 0, 4, 15, 4), 14, "emission 14 must overwrite 15");
        assert_eq!(read_bl_nibble(&bl_io, 0, 3, 15, 4), 13, "-X open air");
        assert_eq!(read_bl_nibble(&bl_io, 0, 5, 15, 4), 0, "+X blocked by stone wall");
        assert_eq!(read_bl_nibble(&bl_io, 1, 4, 0, 4), 13, "+Y across empty section boundary");
        assert_eq!(read_bl_nibble(&bl_io, 1, 5, 0, 4), 12, "around stone wall via sec 1");
        assert_eq!(read_bl_nibble(&bl_io, 1, 4, 12, 4), 1, "top of light cone at Y=28");
        assert_eq!(read_bl_nibble(&bl_io, 1, 4, 13, 4), 0, "Y=29 dark");
    }

    #[test]
    fn pack_biome_columns_2d_and_write_paletted_section_all_versions() {
        for &distinct in &[1usize, 2, 3, 4, 5, 8, 9, 16, 17, 32, 33, 64, 65, 200, 256] {
            let mut cols = [0u8; 256];
            for c in 0..256usize {
                // Include high unsigned biome IDs up to 255 (e.g. 196..255)
                let id = if distinct == 256 {
                    ((255 - c) & 0xFF) as u8
                } else {
                    (255usize - ((c * 7) % distinct)) as u8
                };
                cols[c] = id;
            }
            let mut dst_words = [0xDEAD_BEEFu32; 1024];
            let mut dst_pal = [-1i32; 256];
            let mut meta = [-1i32; 3];
            let wc = unsafe {
                nukkit_chunk_pack_biome_columns_2d(
                    cols.as_ptr(),
                    dst_words.as_mut_ptr(),
                    1024,
                    dst_pal.as_mut_ptr(),
                    256,
                    meta.as_mut_ptr(),
                )
            };
            assert!(wc >= 0, "distinct={distinct} wc={wc}");
            let bits = meta[0];
            let pal_len = meta[1] as usize;
            let ver = meta[2];
            assert_eq!(pal_len, distinct);
            let expected_diff = cols.iter().skip(1).filter(|&&b| b != cols[0]).count() as i32;
            assert_eq!(ver, expected_diff * 16);

            if distinct == 1 {
                assert_eq!(bits, 0);
                assert_eq!(wc, 0);
                assert_eq!(dst_pal[0], cols[0] as i32);
            } else {
                let (_, epw, exp_wc) = valid_section_width(bits).unwrap();
                assert_eq!(wc as usize, exp_wc);
                let mask = (1u32 << (bits as u32)) - 1;
                for col in 0..256usize {
                    for y in 0..16usize {
                        let cell = (col << 4) | y;
                        let slot = ((dst_words[cell / epw] >> (((cell % epw) as u32) * (bits as u32))) & mask) as usize;
                        assert!(slot < pal_len);
                        assert_eq!(dst_pal[slot], cols[col] as i32, "distinct={distinct} col={col} y={y}");
                    }
                }
                // Verify padding bits in padded versions (3, 5, 6) are strictly zero
                if 32 % (bits as u32) != 0 {
                    let pad_mask = !((1u32 << ((epw as u32) * (bits as u32))) - 1);
                    for &w in &dst_words[..exp_wc] {
                        assert_eq!(w & pad_mask, 0, "dirty padding bits for bits={bits}");
                    }
                }
                if SECTION_SIZE % epw != 0 {
                    let tail_bits = ((SECTION_SIZE % epw) as u32) * (bits as u32);
                    let tail_mask = !((1u32 << tail_bits) - 1);
                    assert_eq!(dst_words[exp_wc - 1] & tail_mask, 0, "dirty tail bits for bits={bits}");
                }
            }

            // Round-trip `nukkit_chunk_write_paletted_section`
            let header = (bits << 1) | 1;
            let mut wire = vec![0u8; 1 + (wc as usize) * 4 + (pal_len + 1) * 5];
            let written = unsafe {
                nukkit_chunk_write_paletted_section(
                    header,
                    if wc == 0 { std::ptr::null() } else { dst_words.as_ptr() },
                    wc,
                    dst_pal.as_ptr(),
                    pal_len as i32,
                    wire.as_mut_ptr(),
                    wire.len() as i32,
                )
            };
            assert!(written >= 2, "written={written}");
            let mut ref_wire = vec![0u8; wire.len()];
            ref_wire[0] = header as u8;
            let mut rpos = 1usize;
            if wc > 0 {
                for &w in &dst_words[..wc as usize] {
                    ref_wire[rpos..rpos + 4].copy_from_slice(&w.to_le_bytes());
                    rpos += 4;
                }
                assert!(put_zigzag_varint(&mut ref_wire, &mut rpos, pal_len as i32));
            }
            for &id in &dst_pal[..pal_len] {
                assert!(put_zigzag_varint(&mut ref_wire, &mut rpos, id));
            }
            assert_eq!(&wire[..written as usize], &ref_wire[..rpos], "wire mismatch distinct={distinct}");

            // Undersized buffer returns -2 cleanly
            let too_small = unsafe {
                nukkit_chunk_write_paletted_section(
                    header,
                    if wc == 0 { std::ptr::null() } else { dst_words.as_ptr() },
                    wc,
                    dst_pal.as_ptr(),
                    pal_len as i32,
                    wire.as_mut_ptr(),
                    1,
                )
            };
            assert_eq!(too_small, -2);
        }
    }

    #[test]
    fn scan_leveldb_subchunk_words_and_nbt_palette_hashes_exact_parity() {
        // Build a synthetic LevelDB subchunk storage payload (after the 1-byte version header):
        // 128 LE words (V1 = 512 bytes) + paletteSize (3) + 3 LE NBT root TAG_Compound entries.
        let mut buf = Vec::<u8>::new();
        for i in 0..128u32 {
            buf.extend_from_slice(&(0xA500_0000u32 | i).to_le_bytes());
        }
        let pal_size: i32 = 3;
        buf.extend_from_slice(&pal_size.to_le_bytes());

        fn append_block_nbt(dst: &mut Vec<u8>, name: &str, val: i32) -> (usize, usize) {
            let start = dst.len();
            dst.push(10); // Root TAG_Compound
            dst.extend_from_slice(&0u16.to_le_bytes()); // ""
            // TAG_String "name" = name
            dst.push(8);
            dst.extend_from_slice(&4u16.to_le_bytes());
            dst.extend_from_slice(b"name");
            dst.extend_from_slice(&(name.len() as u16).to_le_bytes());
            dst.extend_from_slice(name.as_bytes());
            // TAG_Compound "states" { TAG_Int "v" = val }
            dst.push(10);
            dst.extend_from_slice(&6u16.to_le_bytes());
            dst.extend_from_slice(b"states");
            dst.push(3);
            dst.extend_from_slice(&1u16.to_le_bytes());
            dst.extend_from_slice(b"v");
            dst.extend_from_slice(&val.to_le_bytes());
            dst.push(0); // end states
            // TAG_Int "version" = 18168865
            dst.push(3);
            dst.extend_from_slice(&7u16.to_le_bytes());
            dst.extend_from_slice(b"version");
            dst.extend_from_slice(&18168865i32.to_le_bytes());
            dst.push(0); // end root
            (start, dst.len())
        }

        let e0 = append_block_nbt(&mut buf, "minecraft:air", 0);
        let e1 = append_block_nbt(&mut buf, "minecraft:stone", 1);
        let e2 = append_block_nbt(&mut buf, "minecraft:oak_stairs", 7);

        let mut words = vec![0u32; 128];
        let mut pairs = vec![0i32; 16];
        let mut meta = [0i32; 2];
        let rc = unsafe {
            nukkit_chunk_scan_leveldb_subchunk(
                buf.as_ptr(),
                buf.len() as i32,
                128,
                words.as_mut_ptr(),
                8,
                pairs.as_mut_ptr(),
                meta.as_mut_ptr(),
            )
        };
        assert_eq!(rc, 0);
        assert_eq!(meta[0], 3);
        assert_eq!(meta[1], 3);
        for i in 0..128usize {
            assert_eq!(words[i], 0xA500_0000u32 | (i as u32));
        }
        assert_eq!(pairs[0], e0.1 as i32);
        assert_eq!(pairs[1], hash_raw_palette_slice(&buf[e0.0..e0.1]));
        assert_eq!(pairs[2], e1.1 as i32);
        assert_eq!(pairs[3], hash_raw_palette_slice(&buf[e1.0..e1.1]));
        assert_eq!(pairs[4], e2.1 as i32);
        assert_eq!(pairs[5], hash_raw_palette_slice(&buf[e2.0..e2.1]));

        // Truncated words payload must return -1 cleanly
        let bad = unsafe {
            nukkit_chunk_scan_leveldb_subchunk(
                buf.as_ptr(),
                100,
                128,
                words.as_mut_ptr(),
                8,
                pairs.as_mut_ptr(),
                meta.as_mut_ptr(),
            )
        };
        assert_eq!(bad, -1);
    }

    #[test]
    fn xray64_hides_only_6neighbor_buried_ores_and_preserves_exposed_ores() {
        // Palette: 0 = air (flags=0, net=0), 1 = stone (flags=OPAQUE, net=10), 2 = diamond_ore (flags=OPAQUE|ORE, net=99)
        let net_ids = [0i32, 10i32, 99i32];
        let pal_flags = [0u8, XRAY_PAL_OPAQUE, XRAY_PAL_OPAQUE | XRAY_PAL_ORE];

        // Fill 4-bit section with stone (local=1), carve an air cave at (5,5,5),
        // place exposed ore at (5,5,6) (adjacent to air at (5,5,5)),
        // and place buried ore at (10,10,10) (all 6 neighbors are stone/ore).
        let mut words = vec![0x1111_1111u32; 512];
        let set_cell = |w: &mut [u32], x: usize, y: usize, z: usize, v: u32| {
            let c = (x << 8) | (z << 4) | y;
            let wi = c >> 3;
            let sh = (c & 7) * 4;
            w[wi] = (w[wi] & !(0xF << sh)) | ((v & 0xF) << sh);
        };
        set_cell(&mut words, 5, 5, 5, 0); // air cave
        set_cell(&mut words, 5, 5, 6, 2); // exposed ore -> MUST stay 99
        set_cell(&mut words, 10, 10, 10, 2); // buried ore -> MUST become 10 (stone)

        let mut hidden = [0u64; 64];
        let h_cnt = unsafe {
            nukkit_chunk_compute_hidden_ores_mask64(
                words.as_ptr(),
                words.len() as i32,
                4,
                pal_flags.as_ptr(),
                3,
                std::ptr::null(),
                1,
                hidden.as_mut_ptr(),
            )
        };
        assert_eq!(h_cnt, 1, "exactly 1 buried ore should be marked hidden");
        let buried_c = (10usize << 8) | (10usize << 4) | 10usize;
        let exposed_c = (5usize << 8) | (6usize << 4) | 5usize;
        assert_eq!((hidden[buried_c >> 6] >> (buried_c & 63)) & 1, 1);
        assert_eq!((hidden[exposed_c >> 6] >> (exposed_c & 63)) & 1, 0);

        // Verify network wire output matches reference section where buried ore was replaced by stone!
        let mut ref_words = words.clone();
        set_cell(&mut ref_words, 10, 10, 10, 1);
        let expected_wire = reference_write_section(&ref_words, 4, &net_ids, 0);

        let mut actual_wire = vec![0u8; 4096];
        let written = unsafe {
            nukkit_chunk_write_network_section_xray64(
                words.as_ptr(),
                words.len() as i32,
                4,
                net_ids.as_ptr(),
                pal_flags.as_ptr(),
                3,
                0,
                10,
                std::ptr::null(),
                1,
                actual_wire.as_mut_ptr(),
                actual_wire.len() as i32,
            )
        };
        assert_eq!(written as usize, expected_wire.len());
        assert_eq!(&actual_wire[..written as usize], expected_wire.as_slice());
    }

    #[test]
    fn biomes_3d_batch_matches_per_section_paletted_writes_and_backrefs() {
        // Section 0: V0 uniform plains (id=1)
        // Section 1: back-ref to section 0 (-1)
        // Section 2: V2 256 words with palette [1, 4, 17]
        // Section 3: back-ref to section 2 (-3)
        let mut words_s2 = vec![0u32; 256];
        for (i, slot) in words_s2.iter_mut().enumerate() {
            *slot = ((i % 3) as u32).wrapping_mul(0x5555_5555);
        }
        let all_pal = [1i32, 1i32, 4i32, 17i32];
        let h_v0 = 1i32; // (0 << 1) | 1
        let h_v2 = (2 << 1) | 1;
        let desc = [
            h_v0, 0, 0, 0, 1,
            -1,   0, 0, 0, 0,
            h_v2, 0, 256, 1, 3,
            -3,   0, 0, 0, 0,
        ];

        let mut batch_out = vec![0u8; 4096];
        let batch_len = unsafe {
            nukkit_chunk_write_biomes_3d_batch(
                4,
                desc.as_ptr(),
                words_s2.as_ptr(),
                words_s2.len() as i32,
                all_pal.as_ptr(),
                all_pal.len() as i32,
                batch_out.as_mut_ptr(),
                batch_out.len() as i32,
            )
        };
        assert!(batch_len > 0);

        let mut s0_bytes = vec![0u8; 64];
        let s0_len = unsafe {
            nukkit_chunk_write_paletted_section(
                h_v0,
                std::ptr::null(),
                0,
                all_pal.as_ptr(),
                1,
                s0_bytes.as_mut_ptr(),
                64,
            )
        } as usize;
        let mut s2_bytes = vec![0u8; 2048];
        let s2_len = unsafe {
            nukkit_chunk_write_paletted_section(
                h_v2,
                words_s2.as_ptr(),
                256,
                all_pal[1..].as_ptr(),
                3,
                s2_bytes.as_mut_ptr(),
                2048,
            )
        } as usize;

        let mut expected = Vec::new();
        expected.extend_from_slice(&s0_bytes[..s0_len]);
        expected.extend_from_slice(&s0_bytes[..s0_len]);
        expected.extend_from_slice(&s2_bytes[..s2_len]);
        expected.extend_from_slice(&s2_bytes[..s2_len]);

        assert_eq!(batch_len as usize, expected.len());
        assert_eq!(&batch_out[..batch_len as usize], expected.as_slice());
    }

    #[test]
    fn unpack_blast_resistances_handles_pow2_and_padded_versions() {
        let pal = [0.0f64, 30.0, 6000.0, 18.0, 15.0];
        for bits in [1i32, 2, 3, 4, 5, 6, 8, 16] {
            let max_pal = pal.len().min(1usize << bits);
            let epw = (32 / bits) as usize;
            let word_cnt = (4096 + epw - 1) / epw;
            let mut words = vec![0u32; word_cnt];
            let mut expected = vec![0.0f64; 4096];
            for idx in 0..4096usize {
                let slot = (idx * 7 + 3) % max_pal;
                expected[idx] = pal[slot];
                words[idx / epw] |= (slot as u32) << (((idx % epw) as u32) * (bits as u32));
            }
            let mut actual = vec![-1.0f64; 4096];
            let rc = unsafe {
                nukkit_chunk_unpack_blast_resistances(
                    words.as_ptr(),
                    words.len() as i32,
                    bits,
                    pal.as_ptr(),
                    max_pal as i32,
                    actual.as_mut_ptr(),
                )
            };
            assert_eq!(rc, 0, "bits={bits}");
            assert_eq!(actual, expected, "bits={bits}");
        }
    }

    #[test]
    fn xxh64_subchunk_heightmap_storage_words_and_data3d_roundtrip() {
        // 1. xxHash64 canonical vectors (empty + >32 byte multi-stripe)
        assert_eq!(unsafe { nukkit_hash_xxh64(0, std::ptr::null(), 0) }, 0xEF46_DB37_51D8_E999);
        let sample = b"1234567890123456789012345678901234567890123"; // 43 bytes
        let h43 = unsafe { nukkit_hash_xxh64(0, sample.as_ptr(), sample.len() as i32) };
        let h43_seed = unsafe { nukkit_hash_xxh64(0x9E37, sample.as_ptr(), sample.len() as i32) };
        assert_ne!(h43, 0);
        assert_ne!(h43, h43_seed);

        // 2. Subchunk heightmap projection (TOO_HIGH, TOO_LOW, HAS_DATA)
        let mut heights = [128i16; 256]; // min_block_y = -64 -> world heightY = 64
        let mut hmap = [0i8; 256];
        // subWorldY = 0 (top = 15): all 64 > 15 -> TOO_HIGH (2)
        assert_eq!(
            unsafe { nukkit_chunk_project_subchunk_heightmap(heights.as_ptr(), -64, 0, hmap.as_mut_ptr()) },
            2
        );
        // subWorldY = 80: all 64 < 80 -> TOO_LOW (3)
        assert_eq!(
            unsafe { nukkit_chunk_project_subchunk_heightmap(heights.as_ptr(), -64, 80, hmap.as_mut_ptr()) },
            3
        );
        // subWorldY = 64: mixed (-1, 0, 15, 16) -> HAS_DATA (1)
        heights[0] = 120; // 56 < 64 -> -1
        heights[1] = 128; // 64 -> 0
        heights[2] = 143; // 79 -> 15
        heights[3] = 160; // 96 > 79 -> 16
        assert_eq!(
            unsafe { nukkit_chunk_project_subchunk_heightmap(heights.as_ptr(), -64, 64, hmap.as_mut_ptr()) },
            1
        );
        assert_eq!(&hmap[..5], &[-1, 0, 15, 16, 0]);

        // 3. Storage words writer (V2 256 words + pal header + 3 runtime ints)
        let words256 = vec![0x1234_5678u32; 256];
        let pal3 = [1i32, 4, 17];
        let mut st_out = vec![0u8; 2048];
        let st_len = unsafe {
            nukkit_chunk_write_storage_words(
                (2 << 1) | 1,
                words256.as_ptr(),
                256,
                1,
                3,
                pal3.as_ptr(),
                3,
                st_out.as_mut_ptr(),
                st_out.len() as i32,
            )
        };
        assert_eq!(st_len, 1 + 256 * 4 + 4 + 3 * 4);
        assert_eq!(st_out[0], 5);

        // 4. Data3d batch write (with both explicit -2 COPY_LAST and automatic byte-equality dedup!) + read roundtrip
        let desc = [
            1,  0,   0, 0, 1, // sec 0: V0 biome=1 (5 bytes)
            1,  0,   0, 0, 1, // sec 1: identical V0 biome=1 -> auto-collapsed to 0xFF (1 byte)!
            5,  0, 256, 0, 3, // sec 2: V2 256 words + [1, 4, 17]
            -2, 0,   0, 0, 0, // sec 3: explicit COPY_LAST -> 0xFF (1 byte)!
        ];
        let mut d3d = vec![0u8; 4096];
        let d3d_len = unsafe {
            nukkit_chunk_write_data3d_batch(
                heights.as_ptr(),
                4,
                desc.as_ptr(),
                words256.as_ptr(),
                256,
                pal3.as_ptr(),
                3,
                d3d.as_mut_ptr(),
                d3d.len() as i32,
            )
        };
        assert_eq!(d3d_len, 512 + 5 + 1 + (1 + 256 * 4 + 4 + 12) + 1);
        assert_eq!(d3d[512 + 5], 0xFF);
        assert_eq!(d3d[d3d_len as usize - 1], 0xFF);

        let mut rd_heights = [0i16; 256];
        let mut rd_desc = [0i32; 4 * 5];
        let mut rd_words = vec![0u32; 1024];
        let mut rd_pal = [0i32; 64];
        let rd_wcnt = unsafe {
            nukkit_chunk_read_data3d_batch(
                d3d.as_ptr(),
                d3d_len,
                4,
                rd_heights.as_mut_ptr(),
                rd_desc.as_mut_ptr(),
                rd_words.as_mut_ptr(),
                rd_words.len() as i32,
                rd_pal.as_mut_ptr(),
                rd_pal.len() as i32,
            )
        };
        assert_eq!(rd_wcnt, 256);
        assert_eq!(rd_heights, heights);
        assert_eq!(rd_desc[0], 0);
        assert_eq!(rd_desc[5], -2);
        assert_eq!(rd_desc[10], 2);
        assert_eq!(rd_desc[15], -2);
        assert_eq!(&rd_words[..256], words256.as_slice());
        assert_eq!(&rd_pal[..4], &[1, 1, 4, 17]);
    }

    #[test]
    fn write_network_section_at_nonzero_offset_matches_exact_slice() {
        let words = vec![0xFFFF_FFFFu32; 128];
        let ids = [0i32, 777i32];
        let expected = reference_write_section(&words, 1, &ids, 0);
        let prefix = 37usize;
        let mut out = vec![0xCCu8; prefix + expected.len() + 32];
        let cap = (out.len() - prefix) as i32;
        let written = unsafe {
            nukkit_chunk_write_network_section_at(
                words.as_ptr(),
                128,
                1,
                ids.as_ptr(),
                2,
                0,
                out.as_mut_ptr(),
                prefix as i32,
                cap,
            )
        };
        assert_eq!(written as usize, expected.len());
        assert!(out[..prefix].iter().all(|&b| b == 0xCC));
        assert_eq!(&out[prefix..prefix + expected.len()], expected.as_slice());
        assert!(out[prefix + expected.len()..].iter().all(|&b| b == 0xCC));
    }

    #[test]
    fn runtime_blocklight_bfs_removal_repropagation_order_view_and_palette_box() {
        // 1. Runtime 3D blocklight BFS (`3x3 x 3` = 27 sections, Y=48..95, center Y=72 -> gy=24):
        //    Place main lamp (level=15) at center chunk (gx=20, gy=24, gz=20) and secondary torch (level=10)
        //    at (gx=26, gy=24, gz=20). First propagate both, then turn off main lamp (`new_level=0`) and verify
        //    darkness removal zeroes the main cone while repropagating the secondary torch's surviving field!
        let span = 3usize;
        let slots = 9 * span;
        let mut sec_meta = [0i32; 27 * 7];
        for slot in 0..slots {
            sec_meta[slot * 7] = SEC_FLAG_EMPTY;
        }
        let mut bl_io = vec![0u8; slots * 2048];
        let pack_root = |gx: i32, gy: i32, gz: i32, lvl: i32| -> i32 {
            (gx & 0x3F) | ((gz & 0x3F) << 6) | ((gy & 0xFFF) << 12) | ((lvl & 0x0F) << 24)
        };
        let roots_on = [pack_root(20, 24, 20, 15), pack_root(26, 24, 20, 10)];
        let m_on = unsafe {
            nukkit_chunk_update_block_light_local(
                span as i32,
                48,
                -64,
                319,
                sec_meta.as_ptr(),
                std::ptr::null(),
                0,
                std::ptr::null(),
                0,
                1,
                roots_on.as_ptr(),
                2,
                bl_io.as_mut_ptr(),
                bl_io.len() as i32,
            )
        };
        assert!(m_on > 0, "m_on={m_on}");
        // Mark modified sections as HAS_EXISTING_BL for the subsequent turn-off tick
        for slot in 0..slots {
            if ((m_on as u64) & (1u64 << slot)) != 0 {
                sec_meta[slot * 7] |= SEC_FLAG_HAS_EXISTING_BL;
            }
        }
        let center_slot = 4 * span + 1; // cdz=1, cdx=1, sec_rel=1
        let west_slot = 3 * span + 1; // cdz=1, cdx=0, sec_rel=1
        assert_eq!(read_bl_nibble(&bl_io, center_slot, 4, 8, 4), 15);
        assert_eq!(read_bl_nibble(&bl_io, west_slot, 15, 8, 4), 10); // gx=15 (5 blocks west of gx=20): 15-5=10

        // Now turn off main lamp at (20, 24, 20) -> 0!
        // At (23, 24, 20) (3 blocks from main lamp, 3 blocks from secondary torch at 26):
        // before: max(15-3=12, 10-3=7) = 12; after: must repropagate from torch at 26 to 10-3 = 7!
        let roots_off = [pack_root(20, 24, 20, 0)];
        let m_off = unsafe {
            nukkit_chunk_update_block_light_local(
                span as i32,
                48,
                -64,
                319,
                sec_meta.as_ptr(),
                std::ptr::null(),
                0,
                std::ptr::null(),
                0,
                1,
                roots_off.as_ptr(),
                1,
                bl_io.as_mut_ptr(),
                bl_io.len() as i32,
            )
        };
        assert!(m_off > 0, "m_off={m_off}");
        assert_eq!(
            read_bl_nibble(&bl_io, center_slot, 4, 8, 4),
            4,
            "extinguished lamp cell receives 10 - 6 = 4 from secondary torch"
        );
        assert_eq!(read_bl_nibble(&bl_io, west_slot, 15, 8, 4), 0, "far west cleared");
        assert_eq!(read_bl_nibble(&bl_io, center_slot, 10, 8, 4), 10, "secondary torch intact");
        assert_eq!(read_bl_nibble(&bl_io, center_slot, 7, 8, 4), 7, "repropagated from secondary torch");

        // Horizontal border overflow root at gx=2 with level=15 reaches gx=-1 -> must return -2 cleanly!
        let roots_border = [pack_root(2, 24, 20, 15)];
        let m_border = unsafe {
            nukkit_chunk_update_block_light_local(
                span as i32,
                48,
                -64,
                319,
                sec_meta.as_ptr(),
                std::ptr::null(),
                0,
                std::ptr::null(),
                0,
                1,
                roots_border.as_ptr(),
                1,
                bl_io.as_mut_ptr(),
                bl_io.len() as i32,
            )
        };
        assert_eq!(m_border, -2);

        // 2. Player view chunk orderer (`nukkit_chunk_order_player_view`):
        //    radius=3, near_ring=1, facing +Z (dir_x=0, dir_z=1), 120-deg cone (cos^2(60)=0.25)
        let mut offsets = Vec::<i32>::new();
        for dx in -3i32..=3 {
            for dz in -3i32..=3 {
                if dx * dx + dz * dz <= 9 {
                    offsets.push((dx << 16) | ((dz as u16) as i32));
                }
            }
        }
        let mk_key = |cx: i32, cz: i32| -> i64 { ((cx as i64) << 32) | ((cz as u32) as i64) };
        let used_keys = [
            mk_key(10, 20),   // center, already sent (bit 0 = 1) -> must NOT load, must NOT unload
            mk_key(10, 21),   // inside, pending (bit 1 = 0) -> MUST load, must NOT unload
            mk_key(100, -50), // far /rtp old chunk (bit 2 = 1) -> MUST unload
            mk_key(13, 23),   // (dx=3, dz=3, distSq=18 > 9) corner inside box -> MUST unload
        ];
        let used_sent_bits = [0b1101u64];
        let mut out_load = vec![0i64; offsets.len()];
        let mut out_unload = vec![0i64; used_keys.len()];
        let mut counts2 = [0i32; 2];
        let rc_view = unsafe {
            nukkit_chunk_order_player_view(
                10,
                20,
                3,
                1,
                FOV_MODE_ZERO_SQRT_CONE,
                0.0,
                1.0,
                0.25,
                offsets.as_ptr(),
                offsets.len() as i32,
                used_keys.as_ptr(),
                used_keys.len() as i32,
                used_sent_bits.as_ptr(),
                1,
                out_load.as_mut_ptr(),
                out_load.len() as i32,
                out_unload.as_mut_ptr(),
                out_unload.len() as i32,
                counts2.as_mut_ptr(),
            )
        };
        assert_eq!(rc_view, 0);
        assert_eq!(counts2[0] as usize, offsets.len() - 1, "all except already-sent center");
        assert_eq!(counts2[1], 2, "far chunk + out-of-circle corner unloaded");
        assert_eq!(&out_unload[..2], &[mk_key(100, -50), mk_key(13, 23)]);
        assert!(!out_load[..counts2[0] as usize].contains(&mk_key(10, 20)));
        assert!(out_load[..counts2[0] as usize].contains(&mk_key(10, 21)));

        // 3. Palette-mask cuboid check across Pow2 (1, 2, 4, 8, 16) and Padded (3, 5, 6) bit widths
        for &bits in &[1i32, 2, 3, 4, 5, 6, 8, 16] {
            let (epw, nw) = if bits == 16 {
                (2usize, 2048usize)
            } else {
                let (_, e, n) = valid_section_width(bits).unwrap();
                (e, n)
            };
            let is_pow2 = if (bits as u32).is_power_of_two() { 1 } else { 0 };
            let mut words = vec![0u32; nw];
            let mineral_slot = if bits == 1 { 1u32 } else { 2u32 };
            // Fill 9x1x9 beacon layer at y=5, x=3..=11, z=4..=12 with `mineral_slot`
            for x in 3..=11usize {
                for z in 4..=12usize {
                    let cell = (x << 8) | (z << 4) | 5;
                    words[cell / epw] |= mineral_slot << (((cell % epw) as u32) * (bits as u32));
                }
            }
            let allow_mask = 1u64 << mineral_slot;
            let ok = unsafe {
                nukkit_chunk_check_palette_mask_box(
                    words.as_ptr(),
                    nw as i32,
                    bits,
                    is_pow2,
                    allow_mask,
                    3,
                    5,
                    4,
                    11,
                    5,
                    12,
                )
            };
            assert_eq!(ok, 1, "beacon 9x9 layer should pass for bits={bits}");
            // Widen to x=2..=11 (includes air slot 0 at x=2) -> must return 0!
            let fail = unsafe {
                nukkit_chunk_check_palette_mask_box(
                    words.as_ptr(),
                    nw as i32,
                    bits,
                    is_pow2,
                    allow_mask,
                    2,
                    5,
                    4,
                    11,
                    5,
                    12,
                )
            };
            assert_eq!(fail, 0, "air border should fail for bits={bits}");
        }
    }
}
