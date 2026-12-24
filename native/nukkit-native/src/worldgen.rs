//! Bit-exact Rust implementation of `NoiseGeneratorOctavesD` / `NoiseGeneratorImprovedD`
//! and `NoiseGeneratorOctavesF` / `NoiseGeneratorImprovedF` for Overworld / Nether terrain generation.

const GRAD_X: [f64; 16] = [
    1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, -1.0, 0.0,
];
const GRAD_Y: [f64; 16] = [
    1.0, 1.0, -1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0,
];
const GRAD_Z: [f64; 16] = [
    0.0, 0.0, 0.0, 0.0, 1.0, 1.0, -1.0, -1.0, 1.0, 1.0, -1.0, -1.0, 0.0, 1.0, 0.0, -1.0,
];

#[inline(always)]
fn lerp(t: f64, a: f64, b: f64) -> f64 {
    a + t * (b - a)
}

#[inline(always)]
fn grad2(hash: i32, x: f64, z: f64) -> f64 {
    let i = (hash & 15) as usize;
    unsafe { *GRAD_X.get_unchecked(i) * x + *GRAD_Z.get_unchecked(i) * z }
}

#[inline(always)]
fn grad3(hash: i32, x: f64, y: f64, z: f64) -> f64 {
    let i = (hash & 15) as usize;
    unsafe {
        *GRAD_X.get_unchecked(i) * x
            + *GRAD_Y.get_unchecked(i) * y
            + *GRAD_Z.get_unchecked(i) * z
    }
}

#[inline(always)]
fn floor_i32(v: f64) -> i32 {
    let i = v as i32;
    if v < (i as f64) { i - 1 } else { i }
}

#[inline(always)]
fn floor_i64(v: f64) -> i64 {
    let i = v as i64;
    if v < (i as f64) { i - 1 } else { i }
}

/// Evaluates `octaves` packed `NoiseGeneratorImprovedD` octaves in a single native call.
///
/// Layout:
/// - `perms_ptr`: `octaves * 512` `i32` entries (concatenated `permutations[512]` per octave)
/// - `coords_ptr`: `octaves * 3` `f64` entries (`[xCoord, yCoord, zCoord]` per octave)
/// - `out_ptr`: `x_size * y_size * z_size` `f64` output array (zeroed and accumulated in place)
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_worldgen_octaves_d(
    perms_ptr: *const i32,
    coords_ptr: *const f64,
    octaves: i32,
    out_ptr: *mut f64,
    x_offset: i32,
    y_offset: i32,
    z_offset: i32,
    x_size: i32,
    y_size: i32,
    z_size: i32,
    x_scale: f64,
    y_scale: f64,
    z_scale: f64,
) -> i32 {
    if perms_ptr.is_null()
        || coords_ptr.is_null()
        || out_ptr.is_null()
        || octaves <= 0
        || octaves > 64
        || x_size <= 0
        || y_size <= 0
        || z_size <= 0
    {
        return -1;
    }
    let oct = octaves as usize;
    let xs = x_size as usize;
    let ys = y_size as usize;
    let zs = z_size as usize;
    let Some(total) = xs.checked_mul(ys).and_then(|v| v.checked_mul(zs)) else {
        return -1;
    };
    if total == 0 || total > 65536 {
        return -1;
    }
    let perms_all = unsafe { std::slice::from_raw_parts(perms_ptr, oct * 512) };
    let coords_all = unsafe { std::slice::from_raw_parts(coords_ptr, oct * 3) };
    let out = unsafe { std::slice::from_raw_parts_mut(out_ptr, total) };

    #[cfg(target_arch = "x86_64")]
    if std::is_x86_feature_detected!("avx2") {
        return unsafe {
            octaves_d_avx2(
                perms_all, coords_all, oct, out, x_offset, y_offset, z_offset, xs, ys, zs,
                x_scale, y_scale, z_scale,
            )
        };
    }

    octaves_d_scalar(
        perms_all, coords_all, oct, out, x_offset, y_offset, z_offset, xs, ys, zs,
        x_scale, y_scale, z_scale,
    )
}

#[inline(always)]
fn validate_perms(perms_all: &[i32]) -> bool {
    // Every permutation lookup indexes up to `perms[p + l]` where `l <= 255`: enforce `0..=255`.
    let mut invalid = 0u32;
    for &p in perms_all {
        invalid |= (p as u32) & !255u32;
    }
    invalid == 0
}

fn octaves_d_scalar(
    perms_all: &[i32],
    coords_all: &[f64],
    oct: usize,
    out: &mut [f64],
    x_offset: i32,
    y_offset: i32,
    z_offset: i32,
    xs: usize,
    ys: usize,
    zs: usize,
    x_scale: f64,
    y_scale: f64,
    z_scale: f64,
) -> i32 {
    if !validate_perms(perms_all) {
        return -1;
    }
    out.fill(0.0);

    let mut freq = 1.0f64;
    for j in 0..oct {
        let perms = &perms_all[j * 512..(j + 1) * 512];
        let x_coord = coords_all[j * 3];
        let y_coord = coords_all[j * 3 + 1];
        let z_coord = coords_all[j * 3 + 2];

        let mut d0 = (x_offset as f64) * freq * x_scale;
        let d1_off = (y_offset as f64) * freq * y_scale;
        let mut d2 = (z_offset as f64) * freq * z_scale;
        let mut k = floor_i64(d0);
        let mut l = floor_i64(d2);
        d0 -= k as f64;
        d2 -= l as f64;
        k %= 16_777_216;
        l %= 16_777_216;
        d0 += k as f64;
        d2 += l as f64;

        let xs_oct = x_scale * freq;
        let ys_oct = y_scale * freq;
        let zs_oct = z_scale * freq;
        let inv_scale = 1.0 / freq;

        if ys == 1 {
            let mut out_idx = 0usize;
            for j2 in 0..xs {
                let mut d17 = d0 + (j2 as f64) * xs_oct + x_coord;
                let i6 = floor_i32(d17);
                let k2 = (i6 & 255) as usize;
                d17 -= i6 as f64;
                let d18 = d17 * d17 * d17 * (d17 * (d17 * 6.0 - 15.0) + 10.0);
                let p_k2 = unsafe { *perms.get_unchecked(k2) as usize };
                let p_k2_1 = unsafe { *perms.get_unchecked(k2 + 1) as usize };
                let p_i5 = unsafe { *perms.get_unchecked(p_k2) as usize };
                let p_j = unsafe { *perms.get_unchecked(p_k2_1) as usize };

                for j6 in 0..zs {
                    let mut d19 = d2 + (j6 as f64) * zs_oct + z_coord;
                    let k6 = floor_i32(d19);
                    let l6 = (k6 & 255) as usize;
                    d19 -= k6 as f64;
                    let d20 = d19 * d19 * d19 * (d19 * (d19 * 6.0 - 15.0) + 10.0);

                    let j5 = p_i5 + l6;
                    let k5 = p_j + l6;
                    unsafe {
                        let g00 = grad2(*perms.get_unchecked(j5), d17, d19);
                        let g10 = grad3(*perms.get_unchecked(k5), d17 - 1.0, 0.0, d19);
                        let g01 = grad3(*perms.get_unchecked(j5 + 1), d17, 0.0, d19 - 1.0);
                        let g11 = grad3(*perms.get_unchecked(k5 + 1), d17 - 1.0, 0.0, d19 - 1.0);
                        let d14 = lerp(d18, g00, g10);
                        let d15 = lerp(d18, g01, g11);
                        let d21 = lerp(d20, d14, d15);
                        *out.get_unchecked_mut(out_idx) += d21 * inv_scale;
                    }
                    out_idx += 1;
                }
            }
        } else {
            let mut out_idx = 0usize;
            let mut prev_l4 = -1i32;
            let mut v1 = 0.0f64;
            let mut v2 = 0.0f64;
            let mut v3 = 0.0f64;
            let mut v4 = 0.0f64;

            for l2 in 0..xs {
                let mut d5 = d0 + (l2 as f64) * xs_oct + x_coord;
                let i3 = floor_i32(d5);
                let j3 = (i3 & 255) as usize;
                d5 -= i3 as f64;
                let d6 = d5 * d5 * d5 * (d5 * (d5 * 6.0 - 15.0) + 10.0);
                let p_j3 = unsafe { *perms.get_unchecked(j3) as usize };
                let p_j3_1 = unsafe { *perms.get_unchecked(j3 + 1) as usize };

                for k3 in 0..zs {
                    let mut d7 = d2 + (k3 as f64) * zs_oct + z_coord;
                    let l3 = floor_i32(d7);
                    let i4 = (l3 & 255) as usize;
                    d7 -= l3 as f64;
                    let d8 = d7 * d7 * d7 * (d7 * (d7 * 6.0 - 15.0) + 10.0);

                    for j4 in 0..ys {
                        let mut d9 = d1_off + (j4 as f64) * ys_oct + y_coord;
                        let k4 = floor_i32(d9);
                        let l4 = k4 & 255;
                        d9 -= k4 as f64;
                        let d10 = d9 * d9 * d9 * (d9 * (d9 * 6.0 - 15.0) + 10.0);

                        if j4 == 0 || l4 != prev_l4 {
                            prev_l4 = l4;
                            let l4u = l4 as usize;
                            unsafe {
                                let ll = p_j3 + l4u;
                                let i1 = (*perms.get_unchecked(ll) as usize) + i4;
                                let j1 = (*perms.get_unchecked(ll + 1) as usize) + i4;
                                let k1 = p_j3_1 + l4u;
                                let l1 = (*perms.get_unchecked(k1) as usize) + i4;
                                let i2 = (*perms.get_unchecked(k1 + 1) as usize) + i4;

                                v1 = lerp(
                                    d6,
                                    grad3(*perms.get_unchecked(i1), d5, d9, d7),
                                    grad3(*perms.get_unchecked(l1), d5 - 1.0, d9, d7),
                                );
                                v2 = lerp(
                                    d6,
                                    grad3(*perms.get_unchecked(j1), d5, d9 - 1.0, d7),
                                    grad3(*perms.get_unchecked(i2), d5 - 1.0, d9 - 1.0, d7),
                                );
                                v3 = lerp(
                                    d6,
                                    grad3(*perms.get_unchecked(i1 + 1), d5, d9, d7 - 1.0),
                                    grad3(*perms.get_unchecked(l1 + 1), d5 - 1.0, d9, d7 - 1.0),
                                );
                                v4 = lerp(
                                    d6,
                                    grad3(*perms.get_unchecked(j1 + 1), d5, d9 - 1.0, d7 - 1.0),
                                    grad3(*perms.get_unchecked(i2 + 1), d5 - 1.0, d9 - 1.0, d7 - 1.0),
                                );
                            }
                        }

                        let d11 = lerp(d10, v1, v2);
                        let d12 = lerp(d10, v3, v4);
                        let d13 = lerp(d8, d11, d12);
                        unsafe {
                            *out.get_unchecked_mut(out_idx) += d13 * inv_scale;
                        }
                        out_idx += 1;
                    }
                }
            }
        }
        freq *= 0.5;
    }
    0
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2")]
unsafe fn octaves_d_avx2(
    perms_all: &[i32],
    coords_all: &[f64],
    oct: usize,
    out: &mut [f64],
    x_offset: i32,
    y_offset: i32,
    z_offset: i32,
    xs: usize,
    ys: usize,
    zs: usize,
    x_scale: f64,
    y_scale: f64,
    z_scale: f64,
) -> i32 {
    use std::arch::x86_64::*;

    if !validate_perms(perms_all) {
        return -1;
    }
    out.fill(0.0);

    let mut freq = 1.0f64;
    for j in 0..oct {
        let perms = &perms_all[j * 512..(j + 1) * 512];
        let x_coord = coords_all[j * 3];
        let y_coord = coords_all[j * 3 + 1];
        let z_coord = coords_all[j * 3 + 2];

        let mut d0 = (x_offset as f64) * freq * x_scale;
        let d1_off = (y_offset as f64) * freq * y_scale;
        let mut d2 = (z_offset as f64) * freq * z_scale;
        let mut k = floor_i64(d0);
        let mut l = floor_i64(d2);
        d0 -= k as f64;
        d2 -= l as f64;
        k %= 16_777_216;
        l %= 16_777_216;
        d0 += k as f64;
        d2 += l as f64;

        let xs_oct = x_scale * freq;
        let ys_oct = y_scale * freq;
        let zs_oct = z_scale * freq;
        let inv_scale = 1.0 / freq;

        if ys == 1 {
            let mut out_idx = 0usize;
            for j2 in 0..xs {
                let mut d17 = d0 + (j2 as f64) * xs_oct + x_coord;
                let i6 = floor_i32(d17);
                let k2 = (i6 & 255) as usize;
                d17 -= i6 as f64;
                let d18 = d17 * d17 * d17 * (d17 * (d17 * 6.0 - 15.0) + 10.0);
                let p_k2 = unsafe { *perms.get_unchecked(k2) as usize };
                let p_k2_1 = unsafe { *perms.get_unchecked(k2 + 1) as usize };
                let p_i5 = unsafe { *perms.get_unchecked(p_k2) as usize };
                let p_j = unsafe { *perms.get_unchecked(p_k2_1) as usize };

                for j6 in 0..zs {
                    let mut d19 = d2 + (j6 as f64) * zs_oct + z_coord;
                    let k6 = floor_i32(d19);
                    let l6 = (k6 & 255) as usize;
                    d19 -= k6 as f64;
                    let d20 = d19 * d19 * d19 * (d19 * (d19 * 6.0 - 15.0) + 10.0);

                    let j5 = p_i5 + l6;
                    let k5 = p_j + l6;
                    unsafe {
                        let g00 = grad2(*perms.get_unchecked(j5), d17, d19);
                        let g10 = grad3(*perms.get_unchecked(k5), d17 - 1.0, 0.0, d19);
                        let g01 = grad3(*perms.get_unchecked(j5 + 1), d17, 0.0, d19 - 1.0);
                        let g11 = grad3(*perms.get_unchecked(k5 + 1), d17 - 1.0, 0.0, d19 - 1.0);
                        let d14 = lerp(d18, g00, g10);
                        let d15 = lerp(d18, g01, g11);
                        let d21 = lerp(d20, d14, d15);
                        *out.get_unchecked_mut(out_idx) += d21 * inv_scale;
                    }
                    out_idx += 1;
                }
            }
        } else {
            let mut out_idx = 0usize;
            let mut prev_l4 = -1i32;
            // v13 = [v1, v3], v24 = [v2, v4] so [d11, d12] = lerp(d10, v13, v24) with zero shuffles!
            let mut v13 = _mm_setzero_pd();
            let mut v24 = _mm_setzero_pd();

            for l2 in 0..xs {
                let mut d5 = d0 + (l2 as f64) * xs_oct + x_coord;
                let i3 = floor_i32(d5);
                let j3 = (i3 & 255) as usize;
                d5 -= i3 as f64;
                let d6 = d5 * d5 * d5 * (d5 * (d5 * 6.0 - 15.0) + 10.0);
                let d5_v = _mm256_set1_pd(d5);
                let d5m1_v = _mm256_set1_pd(d5 - 1.0);
                let d6_v = _mm256_set1_pd(d6);
                let p_j3 = unsafe { *perms.get_unchecked(j3) as usize };
                let p_j3_1 = unsafe { *perms.get_unchecked(j3 + 1) as usize };

                for k3 in 0..zs {
                    let mut d7 = d2 + (k3 as f64) * zs_oct + z_coord;
                    let l3 = floor_i32(d7);
                    let i4 = (l3 & 255) as usize;
                    d7 -= l3 as f64;
                    let d8 = d7 * d7 * d7 * (d7 * (d7 * 6.0 - 15.0) + 10.0);
                    // Lane order: [lane0=v1(z=d7,y=d9), lane1=v3(z=d7-1,y=d9), lane2=v2(z=d7,y=d9-1), lane3=v4(z=d7-1,y=d9-1)]
                    let z_v = _mm256_set_pd(d7 - 1.0, d7, d7 - 1.0, d7);

                    for j4 in 0..ys {
                        let mut d9 = d1_off + (j4 as f64) * ys_oct + y_coord;
                        let k4 = floor_i32(d9);
                        let l4 = k4 & 255;
                        d9 -= k4 as f64;
                        let d10 = d9 * d9 * d9 * (d9 * (d9 * 6.0 - 15.0) + 10.0);

                        if j4 == 0 || l4 != prev_l4 {
                            prev_l4 = l4;
                            let l4u = l4 as usize;
                            unsafe {
                                let ll = p_j3 + l4u;
                                let i1 = (*perms.get_unchecked(ll) as usize) + i4;
                                let j1 = (*perms.get_unchecked(ll + 1) as usize) + i4;
                                let k1 = p_j3_1 + l4u;
                                let l1 = (*perms.get_unchecked(k1) as usize) + i4;
                                let i2 = (*perms.get_unchecked(k1 + 1) as usize) + i4;

                                let hl0 = (*perms.get_unchecked(i1) & 15) as usize;
                                let hl1 = (*perms.get_unchecked(i1 + 1) & 15) as usize;
                                let hl2 = (*perms.get_unchecked(j1) & 15) as usize;
                                let hl3 = (*perms.get_unchecked(j1 + 1) & 15) as usize;

                                let hr0 = (*perms.get_unchecked(l1) & 15) as usize;
                                let hr1 = (*perms.get_unchecked(l1 + 1) & 15) as usize;
                                let hr2 = (*perms.get_unchecked(i2) & 15) as usize;
                                let hr3 = (*perms.get_unchecked(i2 + 1) & 15) as usize;

                                let y_v = _mm256_set_pd(d9 - 1.0, d9 - 1.0, d9, d9);

                                let gxl = _mm256_set_pd(
                                    *GRAD_X.get_unchecked(hl3),
                                    *GRAD_X.get_unchecked(hl2),
                                    *GRAD_X.get_unchecked(hl1),
                                    *GRAD_X.get_unchecked(hl0),
                                );
                                let gyl = _mm256_set_pd(
                                    *GRAD_Y.get_unchecked(hl3),
                                    *GRAD_Y.get_unchecked(hl2),
                                    *GRAD_Y.get_unchecked(hl1),
                                    *GRAD_Y.get_unchecked(hl0),
                                );
                                let gzl = _mm256_set_pd(
                                    *GRAD_Z.get_unchecked(hl3),
                                    *GRAD_Z.get_unchecked(hl2),
                                    *GRAD_Z.get_unchecked(hl1),
                                    *GRAD_Z.get_unchecked(hl0),
                                );
                                // Exact IEEE-754 order without FMA: (gx * x + gy * y) + gz * z
                                let left = _mm256_add_pd(
                                    _mm256_add_pd(_mm256_mul_pd(gxl, d5_v), _mm256_mul_pd(gyl, y_v)),
                                    _mm256_mul_pd(gzl, z_v),
                                );

                                let gxr = _mm256_set_pd(
                                    *GRAD_X.get_unchecked(hr3),
                                    *GRAD_X.get_unchecked(hr2),
                                    *GRAD_X.get_unchecked(hr1),
                                    *GRAD_X.get_unchecked(hr0),
                                );
                                let gyr = _mm256_set_pd(
                                    *GRAD_Y.get_unchecked(hr3),
                                    *GRAD_Y.get_unchecked(hr2),
                                    *GRAD_Y.get_unchecked(hr1),
                                    *GRAD_Y.get_unchecked(hr0),
                                );
                                let gzr = _mm256_set_pd(
                                    *GRAD_Z.get_unchecked(hr3),
                                    *GRAD_Z.get_unchecked(hr2),
                                    *GRAD_Z.get_unchecked(hr1),
                                    *GRAD_Z.get_unchecked(hr0),
                                );
                                let right = _mm256_add_pd(
                                    _mm256_add_pd(_mm256_mul_pd(gxr, d5m1_v), _mm256_mul_pd(gyr, y_v)),
                                    _mm256_mul_pd(gzr, z_v),
                                );

                                let v_all = _mm256_add_pd(left, _mm256_mul_pd(d6_v, _mm256_sub_pd(right, left)));
                                v13 = _mm256_castpd256_pd128(v_all);
                                v24 = _mm256_extractf128_pd(v_all, 1);
                            }
                        }

                        let d10_v = _mm_set1_pd(d10);
                        let d11_12 = _mm_add_pd(v13, _mm_mul_pd(d10_v, _mm_sub_pd(v24, v13)));
                        let d11 = _mm_cvtsd_f64(d11_12);
                        let d12 = _mm_cvtsd_f64(_mm_unpackhi_pd(d11_12, d11_12));
                        let d13 = lerp(d8, d11, d12);
                        unsafe {
                            *out.get_unchecked_mut(out_idx) += d13 * inv_scale;
                        }
                        out_idx += 1;
                    }
                }
            }
        }
        freq *= 0.5;
    }
    0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn octaves_d_basic_sanity() {
        let mut perms = vec![0i32; 8 * 512];
        for o in 0..8 {
            for i in 0..256 {
                let v = ((i * 7 + o * 13) & 255) as i32;
                perms[o * 512 + i] = v;
                perms[o * 512 + i + 256] = v;
            }
        }
        let coords = vec![12.5f64; 8 * 3];
        let mut out = vec![0.0f64; 5 * 33 * 5];
        let rc = unsafe {
            nukkit_worldgen_octaves_d(
                perms.as_ptr(),
                coords.as_ptr(),
                8,
                out.as_mut_ptr(),
                4,
                0,
                -8,
                5,
                33,
                5,
                11.406866,
                4.277575,
                11.406866,
            )
        };
        assert_eq!(rc, 0);
        assert!(out.iter().any(|&v| v != 0.0));
        assert!(out.iter().all(|v| v.is_finite()));

        #[cfg(target_arch = "x86_64")]
        if std::is_x86_feature_detected!("avx2") {
            let mut out_scalar = vec![0.0f64; 5 * 33 * 5];
            let mut out_avx2 = vec![0.0f64; 5 * 33 * 5];
            let rc_s = octaves_d_scalar(
                &perms, &coords, 8, &mut out_scalar, -123456, 3, 789012, 5, 33, 5,
                11.406866, 4.277575, 11.406866,
            );
            let rc_a = unsafe {
                octaves_d_avx2(
                    &perms, &coords, 8, &mut out_avx2, -123456, 3, 789012, 5, 33, 5,
                    11.406866, 4.277575, 11.406866,
                )
            };
            assert_eq!(rc_s, 0);
            assert_eq!(rc_a, 0);
            for (idx, (a, b)) in out_scalar.iter().zip(out_avx2.iter()).enumerate() {
                assert_eq!(a.to_bits(), b.to_bits(), "AVX2 bit mismatch at idx {idx}: {a} vs {b}");
            }
        }
    }
}
