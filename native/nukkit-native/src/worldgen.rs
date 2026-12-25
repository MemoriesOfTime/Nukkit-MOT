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

// ---------- Fused Whole-Chunk OverworldTerrain Synthesis (ABI v11) ----------

const GRAD_F_X: [f32; 16] = [
    1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, -1.0, 0.0,
];
const GRAD_F_Y: [f32; 16] = [
    1.0, 1.0, -1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0,
];
const GRAD_F_Z: [f32; 16] = [
    0.0, 0.0, 0.0, 0.0, 1.0, 1.0, -1.0, -1.0, 1.0, 1.0, -1.0, -1.0, 0.0, 1.0, 0.0, -1.0,
];
const OVERWORLD_WEIGHTS: [i32; 5] = [1, 4, 6, 4, 1];

pub const SEC_KIND_EMPTY_AIR: i32 = 0;
pub const SEC_KIND_UNIFORM_STONE: i32 = 1;
pub const SEC_KIND_UNIFORM_WATER: i32 = 2;
pub const SEC_KIND_V1_AIR_STONE: i32 = 3;
pub const SEC_KIND_V2_AIR_STONE_WATER: i32 = 4;

#[inline(always)]
fn lerp_f32(t: f32, a: f32, b: f32) -> f32 {
    a + t * (b - a)
}

#[inline(always)]
fn grad2_f32(hash: i32, x: f32, z: f32) -> f32 {
    let i = (hash & 15) as usize;
    unsafe { *GRAD_F_X.get_unchecked(i) * x + *GRAD_F_Z.get_unchecked(i) * z }
}

#[inline(always)]
fn grad3_f32(hash: i32, x: f32, y: f32, z: f32) -> f32 {
    let i = (hash & 15) as usize;
    unsafe {
        *GRAD_F_X.get_unchecked(i) * x
            + *GRAD_F_Y.get_unchecked(i) * y
            + *GRAD_F_Z.get_unchecked(i) * z
    }
}

#[inline(always)]
fn floor_f32_i32(f: f32) -> i32 {
    let i = f as i32;
    if f >= (i as f32) { i } else { i - 1 }
}

/// Evaluates a single `1x1x1` (`ySize == 1`) point of `NoiseGeneratorOctavesF` at `0-ULP` parity
/// with `OverworldTerrain.Grid.sampleDepth`.
#[inline]
fn sample_octaves_f_point_2d(
    perms_all: &[i32],
    coords_all: &[f32],
    oct: usize,
    x_offset: i32,
    z_offset: i32,
    x_scale: f32,
    z_scale: f32,
) -> f32 {
    let mut acc = 0.0f32;
    let mut d3 = 1.0f32;
    for j in 0..oct {
        let perms = &perms_all[j * 512..(j + 1) * 512];
        let x_coord = coords_all[j * 3];
        let z_coord = coords_all[j * 3 + 2];

        let mut d0 = (x_offset as f32) * d3 * x_scale;
        let mut d2 = (z_offset as f32) * d3 * z_scale;
        let mut k = floor_f32_i32(d0);
        let mut l = floor_f32_i32(d2);
        d0 -= k as f32;
        d2 -= l as f32;
        k %= 16_777_216;
        l %= 16_777_216;
        d0 += k as f32;
        d2 += l as f32;

        let d16 = 1.0f32 / d3;
        let mut d17 = d0 + x_coord;
        let mut i6 = d17 as i32;
        if d17 < (i6 as f32) {
            i6 -= 1;
        }
        let k2 = (i6 & 255) as usize;
        d17 -= i6 as f32;
        let d18 = d17 * d17 * d17 * (d17 * (d17 * 6.0f32 - 15.0f32) + 10.0f32);

        let mut d19 = d2 + z_coord;
        let mut k6 = d19 as i32;
        if d19 < (k6 as f32) {
            k6 -= 1;
        }
        let l6 = (k6 & 255) as usize;
        d19 -= k6 as f32;
        let d20 = d19 * d19 * d19 * (d19 * (d19 * 6.0f32 - 15.0f32) + 10.0f32);

        unsafe {
            let i5 = *perms.get_unchecked(k2) as usize;
            let j5 = (*perms.get_unchecked(i5) as usize) + l6;
            let jp = *perms.get_unchecked(k2 + 1) as usize;
            let k5 = (*perms.get_unchecked(jp) as usize) + l6;
            let d14 = lerp_f32(
                d18,
                grad2_f32(*perms.get_unchecked(j5), d17, d19),
                grad3_f32(*perms.get_unchecked(k5), d17 - 1.0f32, 0.0f32, d19),
            );
            let d15 = lerp_f32(
                d18,
                grad3_f32(*perms.get_unchecked(j5 + 1), d17, 0.0f32, d19 - 1.0f32),
                grad3_f32(*perms.get_unchecked(k5 + 1), d17 - 1.0f32, 0.0f32, d19 - 1.0f32),
            );
            let d21 = lerp_f32(d20, d14, d15);
            acc += d21 * d16;
        }
        d3 = ((d3 as f64) / 2.0f64) as f32;
    }
    acc
}

#[inline(always)]
fn overworld_depth_offset(noise: f32) -> f32 {
    let mut depth = noise / 8000.0f32;
    if depth < 0.0f32 {
        depth *= -0.3f32;
    }
    depth = depth * 3.0f32 - 2.0f32;
    if depth < 0.0f32 {
        let half = depth / 2.0f32;
        let clamped = if half < -1.0f32 { -1.0f32 } else { half };
        clamped / 1.4f32 / 2.0f32
    } else {
        let clamped = if depth > 1.0f32 { 1.0f32 } else { depth };
        clamped / 8.0f32
    }
}

/// Fused whole-chunk `OverworldTerrain.generate` kernel (`0-ULP` parity with Java).
///
/// Evaluates all 4 Perlin octave fields (`depth`, `main`, `minimum`, `maximum`), 25 smoothed
/// 33-layer density columns, and 65,536 trilinearly interpolated blocks (`y = 0..255`), packing
/// the 16 subchunks directly into `StateBlockStorage`-compatible `V1` (`128` words) or `V2` (`256` words)
/// slices inside `out_words4096_ptr` (`16 * 256` `u32` words):
/// - `out_sec_kinds16_ptr[sec]`: `SEC_KIND_EMPTY_AIR (0)`, `SEC_KIND_UNIFORM_STONE (1)`,
///   `SEC_KIND_UNIFORM_WATER (2)`, `SEC_KIND_V1_AIR_STONE (3)`, or `SEC_KIND_V2_AIR_STONE_WATER (4)`.
/// - `out_top_y256_ptr[(x << 4) | z]`: highest non-air Y (`0..=255`) or `-1` if column is all air.
///
/// Note: when a plugin subclasses `NoiseGeneratorOctavesF`, Java passes `depth_perms_ptr = null`
/// and supplies pre-sampled `depth25_override_ptr[0..25]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_worldgen_overworld_terrain(
    chunk_x: i32,
    chunk_z: i32,
    sea_height: i32,
    depth_perms_ptr: *const i32,
    depth_coords_ptr: *const f32,
    depth_octaves: i32,
    depth25_override_ptr: *const f32,
    main_perms_ptr: *const i32,
    main_coords_ptr: *const f64,
    main_octaves: i32,
    min_perms_ptr: *const i32,
    min_coords_ptr: *const f64,
    min_octaves: i32,
    max_perms_ptr: *const i32,
    max_coords_ptr: *const f64,
    max_octaves: i32,
    samples162_ptr: *const f32,
    out_words4096_ptr: *mut u32,
    out_sec_kinds16_ptr: *mut i32,
    out_top_y256_ptr: *mut i32,
) -> i32 {
    if main_perms_ptr.is_null()
        || main_coords_ptr.is_null()
        || min_perms_ptr.is_null()
        || min_coords_ptr.is_null()
        || max_perms_ptr.is_null()
        || max_coords_ptr.is_null()
        || samples162_ptr.is_null()
        || out_words4096_ptr.is_null()
        || out_sec_kinds16_ptr.is_null()
        || out_top_y256_ptr.is_null()
        || main_octaves <= 0
        || main_octaves > 64
        || min_octaves <= 0
        || min_octaves > 64
        || max_octaves <= 0
        || max_octaves > 64
    {
        return -1;
    }

    let grid_x = chunk_x.wrapping_shl(2);
    let grid_z = chunk_z.wrapping_shl(2);

    let mut depth = [0.0f32; 25];
    if !depth_perms_ptr.is_null() {
        if depth_coords_ptr.is_null() || depth_octaves <= 0 || depth_octaves > 64 {
            return -1;
        }
        let d_oct = depth_octaves as usize;
        let d_perms = unsafe { std::slice::from_raw_parts(depth_perms_ptr, d_oct * 512) };
        if !validate_perms(d_perms) {
            return -1;
        }
        let d_coords = unsafe { std::slice::from_raw_parts(depth_coords_ptr, d_oct * 3) };
        for i in 0..25usize {
            depth[i] = sample_octaves_f_point_2d(
                d_perms,
                d_coords,
                d_oct,
                grid_x.wrapping_add((i / 5) as i32),
                grid_z.wrapping_add((i % 5) as i32),
                200.0f32,
                200.0f32,
            );
        }
    } else if !depth25_override_ptr.is_null() {
        let d_in = unsafe { std::slice::from_raw_parts(depth25_override_ptr, 25) };
        depth.copy_from_slice(d_in);
    } else {
        return -1;
    }

    // Exact Java float-literal-widened-to-double scales from `OverworldTerrain.generate`:
    let main_sx = 11.406866f32 as f64;
    let main_sy = 4.277575f32 as f64;
    let lim_s = 684.412f32 as f64;

    let mut main_buf = [0.0f64; 5 * 33 * 5];
    let mut min_buf = [0.0f64; 5 * 33 * 5];
    let mut max_buf = [0.0f64; 5 * 33 * 5];

    if unsafe {
        nukkit_worldgen_octaves_d(
            main_perms_ptr,
            main_coords_ptr,
            main_octaves,
            main_buf.as_mut_ptr(),
            grid_x,
            0,
            grid_z,
            5,
            33,
            5,
            main_sx,
            main_sy,
            main_sx,
        )
    } != 0
    {
        return -1;
    }
    if unsafe {
        nukkit_worldgen_octaves_d(
            min_perms_ptr,
            min_coords_ptr,
            min_octaves,
            min_buf.as_mut_ptr(),
            grid_x,
            0,
            grid_z,
            5,
            33,
            5,
            lim_s,
            lim_s,
            lim_s,
        )
    } != 0
    {
        return -1;
    }
    if unsafe {
        nukkit_worldgen_octaves_d(
            max_perms_ptr,
            max_coords_ptr,
            max_octaves,
            max_buf.as_mut_ptr(),
            grid_x,
            0,
            grid_z,
            5,
            33,
            5,
            lim_s,
            lim_s,
            lim_s,
        )
    } != 0
    {
        return -1;
    }

    let samples = unsafe { std::slice::from_raw_parts(samples162_ptr, 162) };
    let mut density = [0.0f32; 5 * 5 * 33];

    for index in 0..25usize {
        let mut height = 0.0f32;
        let mut variation = 0.0f32;
        let start = (index / 5) * 9 + (index % 5);
        for dx in 0..5usize {
            for dz in 0..5usize {
                let s_idx = (start + dx * 9 + dz) * 2;
                let weight = ((OVERWORLD_WEIGHTS[dx] * OVERWORLD_WEIGHTS[dz]) as f32) / 256.0f32;
                height += samples[s_idx] * weight;
                variation += samples[s_idx + 1] * weight;
            }
        }

        let base = (height * 4.0f32 - 1.0f32) / 8.0f32 + overworld_depth_offset(depth[index]) * 0.2f32;
        let center = 8.5f32 + base * 8.5f32 / 2.0f32;
        let spread = variation * 0.9f32 + 0.1f32;
        let first = index * 33;

        for y in 0..33usize {
            let i = first + y;
            let low = min_buf[i] / 512.0f64;
            let high = max_buf[i] / 512.0f64;
            let cand_w = (high - low).abs() * (spread as f64) * 2.5f64;
            let width = if cand_w > 10.0f64 { cand_w } else { 10.0f64 };
            let slide = (main_buf[i] / width + 1.0f64) / 2.0f64;
            let mut offset = if slide < 0.0f64 {
                low
            } else if slide > 1.0f64 {
                high
            } else {
                low + (high - low) * slide
            };
            if offset < 0.0f64 {
                offset *= 0.25f64;
            }
            let y_term = (((y as f32) - center) * 6.0f32 / spread) as f64;
            let mut value = (offset - y_term) as f32;
            if y > 29 {
                let fade = ((y - 29) as f32) / 3.0f32;
                value = value * (1.0f32 - fade) - 10.0f32 * fade;
            }
            density[i] = value;
        }

        let mut previous = density[first];
        for i in (first + 1)..(first + 29) {
            let current = density[i];
            density[i] = (previous + 6.0f32 * current + density[i + 1]) / 8.0f32;
            previous = current;
        }
    }

    let out_words = unsafe { std::slice::from_raw_parts_mut(out_words4096_ptr, 16 * 256) };
    let out_kinds = unsafe { std::slice::from_raw_parts_mut(out_sec_kinds16_ptr, 16) };
    let out_top = unsafe { std::slice::from_raw_parts_mut(out_top_y256_ptr, 256) };

    #[inline(always)]
    fn interp_density(density: &[f32; 825], i: usize, x: usize, z: usize) -> f64 {
        let tx = ((x & 3) as f64) * 0.25f64;
        let near = lerp(tx, density[i] as f64, density[i + 5 * 33] as f64);
        let far = lerp(tx, density[i + 33] as f64, density[i + 6 * 33] as f64);
        lerp(((z & 3) as f64) * 0.25f64, near, far)
    }

    // Track per-section presence masks across all 256 columns:
    // bit 0 = has AIR, bit 1 = has STONE, bit 2 = has STILL_WATER
    let mut sec_presence = [0u8; 16];

    for column in 0..256usize {
        let x = column >> 4;
        let z = column & 15;
        let mut index = ((x >> 2) * 5 + (z >> 2)) * 33;
        let mut lower = interp_density(&density, index, x, z);
        let mut top_y = -1i32;

        for sec in 0..16usize {
            let mut v2_word = 0u32;
            let mut pres = 0u8;
            for half in 0..2usize {
                index += 1;
                let upper = interp_density(&density, index, x, z);
                let y_base = (sec * 16 + half * 8) as i32;
                let bit_base = (half * 16) as u32;
                for dy in 0..8usize {
                    let solid = lerp((dy as f64) * 0.125f64, lower, upper) > 0.0f64;
                    let y = y_base + (dy as i32);
                    if solid {
                        v2_word |= 1u32 << (bit_base + (dy as u32) * 2);
                        pres |= 2;
                        top_y = y;
                    } else if y <= sea_height {
                        v2_word |= 2u32 << (bit_base + (dy as u32) * 2);
                        pres |= 4;
                        top_y = y;
                    } else {
                        pres |= 1;
                    }
                }
                lower = upper;
            }
            out_words[(sec << 8) | column] = v2_word;
            sec_presence[sec] |= pres;
        }
        out_top[column] = top_y;
    }

    // Classify each of the 16 sections and compact AIR+STONE-only sections from V2 (256 words) into V1 (128 words)!
    for sec in 0..16usize {
        let pres = sec_presence[sec];
        let sec_slice = &mut out_words[sec * 256..(sec + 1) * 256];
        match pres {
            0 | 1 => {
                out_kinds[sec] = SEC_KIND_EMPTY_AIR;
            }
            2 => {
                out_kinds[sec] = SEC_KIND_UNIFORM_STONE;
            }
            4 => {
                out_kinds[sec] = SEC_KIND_UNIFORM_WATER;
            }
            3 => {
                // Only AIR (0) and STONE (1) present: pack 2 V2 words (even bits only) into 1 V1 word!
                for w1 in 0..128usize {
                    let c0 = sec_slice[w1 * 2];
                    let c1 = sec_slice[w1 * 2 + 1];
                    // Extract the 16 even bits of c0 and c1 (`0x5555_5555` -> `u16`)
                    let b0 = compress_even_bits_u32(c0);
                    let b1 = compress_even_bits_u32(c1);
                    sec_slice[w1] = (b0 as u32) | ((b1 as u32) << 16);
                }
                out_kinds[sec] = SEC_KIND_V1_AIR_STONE;
            }
            _ => {
                out_kinds[sec] = SEC_KIND_V2_AIR_STONE_WATER;
            }
        }
    }

    0
}

#[inline(always)]
fn compress_even_bits_u32(mut x: u32) -> u16 {
    x &= 0x5555_5555;
    x = (x | (x >> 1)) & 0x3333_3333;
    x = (x | (x >> 2)) & 0x0F0F_0F0F;
    x = (x | (x >> 4)) & 0x00FF_00FF;
    x = (x | (x >> 8)) & 0x0000_FFFF;
    x as u16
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

    #[test]
    fn overworld_terrain_fused_synthesis_produces_stone_water_and_air_sections() {
        let mut perms16 = vec![0i32; 16 * 512];
        for o in 0..16 {
            for i in 0..256 {
                let v = ((i * 17 + o * 31) & 255) as i32;
                perms16[o * 512 + i] = v;
                perms16[o * 512 + i + 256] = v;
            }
        }
        let coords_f = vec![7.25f32; 16 * 3];
        let coords_d16 = vec![11.5f64; 16 * 3];
        let coords_d8 = vec![3.75f64; 8 * 3];
        let mut samples = [0.0f32; 162];
        for i in 0..81 {
            // Mix ocean (-0.5) and hills (0.4) across the chunk so stone, water, and air all appear!
            samples[i * 2] = if i % 2 == 0 { -0.5 } else { 0.45 };
            samples[i * 2 + 1] = 0.25;
        }
        let mut words = vec![0u32; 4096];
        let mut kinds = [0i32; 16];
        let mut top_y = [0i32; 256];

        let rc = unsafe {
            nukkit_worldgen_overworld_terrain(
                3,
                -5,
                64,
                perms16.as_ptr(),
                coords_f.as_ptr(),
                16,
                std::ptr::null(),
                perms16.as_ptr(),
                coords_d8.as_ptr(),
                8,
                perms16.as_ptr(),
                coords_d16.as_ptr(),
                16,
                perms16.as_ptr(),
                coords_d16.as_ptr(),
                16,
                samples.as_ptr(),
                words.as_mut_ptr(),
                kinds.as_mut_ptr(),
                top_y.as_mut_ptr(),
            )
        };
        assert_eq!(rc, 0);
        // Bottom section y=0..15 must be solid stone; top section y=240..255 must be empty air!
        assert_eq!(kinds[0], SEC_KIND_UNIFORM_STONE);
        assert_eq!(kinds[15], SEC_KIND_EMPTY_AIR);
        assert!(top_y.iter().all(|&y| y >= 64 && y < 240));
    }
}
