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
    v.floor() as i32
}

#[inline(always)]
fn floor_i64(v: f64) -> i64 {
    let i = v as i64;
    if v < (i as f64) { i - 1 } else { i }
}

ffi_export! { -1;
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
    f.floor() as i32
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

ffi_export! { -1;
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

// ---------- ABI v12: OverworldClimate + 3D Cave Biomes + Caves + Ore + Nether ----------

const CLIMATE_SECOND_SCALE: f64 = 1.0181268882175227;
const OVERWORLD_CLIMATE_TOTAL_OCTAVES: usize = 23; // 3 + 2 + 2 + 9 + 4 + 3
const TEMPERATURE_BANDS: [f64; 4] = [-0.45, -0.15, 0.2, 0.55];
const HUMIDITY_BANDS: [f64; 4] = [-0.35, -0.1, 0.1, 0.3];
const EROSION_BANDS: [f64; 6] = [-0.78, -0.375, -0.2225, 0.05, 0.45, 0.55];

// Built-in EnumBiome IDs used by OverworldClimate & Nether:
const BIOME_OCEAN: u8 = 0;
const BIOME_PLAINS: u8 = 1;
const BIOME_DESERT: u8 = 2;
const BIOME_EXTREME_HILLS: u8 = 3;
const BIOME_FOREST: u8 = 4;
const BIOME_TAIGA: u8 = 5;
const BIOME_SWAMP: u8 = 6;
const BIOME_RIVER: u8 = 7;
const BIOME_HELL: u8 = 8;
const BIOME_FROZEN_RIVER: u8 = 11;
const BIOME_ICE_PLAINS: u8 = 12;
const BIOME_MUSHROOM_ISLAND: u8 = 14;
const BIOME_BEACH: u8 = 16;
const BIOME_JUNGLE: u8 = 21;
const BIOME_JUNGLE_EDGE: u8 = 23;
const BIOME_DEEP_OCEAN: u8 = 24;
const BIOME_STONE_BEACH: u8 = 25;
const BIOME_COLD_BEACH: u8 = 26;
const BIOME_BIRCH_FOREST: u8 = 27;
const BIOME_ROOFED_FOREST: u8 = 29;
const BIOME_COLD_TAIGA: u8 = 30;
const BIOME_MEGA_TAIGA: u8 = 32;
const BIOME_EXTREME_HILLS_PLUS: u8 = 34;
const BIOME_SAVANNA: u8 = 35;
const BIOME_SAVANNA_PLATEAU: u8 = 36;
const BIOME_MESA: u8 = 37;
const BIOME_MESA_PLATEAU_F: u8 = 38;
const BIOME_WARM_OCEAN: u8 = 40;
const BIOME_LUKEWARM_OCEAN: u8 = 42;
const BIOME_DEEP_LUKEWARM_OCEAN: u8 = 43;
const BIOME_COLD_OCEAN: u8 = 44;
const BIOME_DEEP_COLD_OCEAN: u8 = 45;
const BIOME_NEW_FROZEN_OCEAN: u8 = 46;
const BIOME_DEEP_FROZEN_OCEAN: u8 = 47;
const BIOME_BAMBOO_JUNGLE: u8 = 48;
const BIOME_SUNFLOWER_PLAINS: u8 = 129;
const BIOME_EXTREME_HILLS_M: u8 = 131;
const BIOME_FLOWER_FOREST: u8 = 132;
const BIOME_ICE_PLAINS_SPIKES: u8 = 140;
const BIOME_BIRCH_FOREST_M: u8 = 155;
const BIOME_MEGA_SPRUCE_TAIGA: u8 = 160;
const BIOME_SAVANNA_M: u8 = 163;
const BIOME_MESA_BRYCE: u8 = 165;
const BIOME_SOUL_SAND_VALLEY: u8 = 178;
const BIOME_CRIMSON_FOREST: u8 = 179;
const BIOME_WARPED_FOREST: u8 = 180;
const BIOME_BASALT_DELTAS: u8 = 181;
const BIOME_JAGGED_PEAKS: u8 = 182;
const BIOME_FROZEN_PEAKS: u8 = 183;
const BIOME_SNOWY_SLOPES: u8 = 184;
const BIOME_GROVE: u8 = 185;
const BIOME_MEADOW: u8 = 186;
const BIOME_LUSH_CAVES: u8 = 187;
const BIOME_DRIPSTONE_CAVES: u8 = 188;
const BIOME_STONY_PEAKS: u8 = 189;
const BIOME_DEEP_DARK: u8 = 190;
const BIOME_MANGROVE_SWAMP: u8 = 191;
const BIOME_CHERRY_GROVE: u8 = 192;
const BIOME_PALE_GARDEN: u8 = 193;
const BIOME_SULFUR_CAVES: u8 = 194;
const BIOME_DAPPLED_FOREST: u8 = 195;
const BIOME_ICE_CAVES: u8 = 196;
const BIOME_NONE: u8 = 0xFF;

const OCEANS_TABLE: [u8; 5] = [
    BIOME_NEW_FROZEN_OCEAN,
    BIOME_COLD_OCEAN,
    BIOME_OCEAN,
    BIOME_LUKEWARM_OCEAN,
    BIOME_WARM_OCEAN,
];
const DEEP_OCEANS_TABLE: [u8; 5] = [
    BIOME_DEEP_FROZEN_OCEAN,
    BIOME_DEEP_COLD_OCEAN,
    BIOME_DEEP_OCEAN,
    BIOME_DEEP_LUKEWARM_OCEAN,
    BIOME_WARM_OCEAN,
];
const MIDDLE_TABLE: [[u8; 5]; 5] = [
    [BIOME_ICE_PLAINS, BIOME_ICE_PLAINS, BIOME_ICE_PLAINS, BIOME_COLD_TAIGA, BIOME_TAIGA],
    [BIOME_PLAINS, BIOME_PLAINS, BIOME_FOREST, BIOME_TAIGA, BIOME_MEGA_SPRUCE_TAIGA],
    [BIOME_FLOWER_FOREST, BIOME_PLAINS, BIOME_FOREST, BIOME_BIRCH_FOREST, BIOME_ROOFED_FOREST],
    [BIOME_SAVANNA, BIOME_SAVANNA, BIOME_FOREST, BIOME_JUNGLE, BIOME_JUNGLE],
    [BIOME_DESERT, BIOME_DESERT, BIOME_DESERT, BIOME_DESERT, BIOME_DESERT],
];
const MIDDLE_VARIANTS_TABLE: [[u8; 5]; 5] = [
    [BIOME_ICE_PLAINS_SPIKES, BIOME_NONE, BIOME_COLD_TAIGA, BIOME_NONE, BIOME_NONE],
    [BIOME_DAPPLED_FOREST, BIOME_NONE, BIOME_NONE, BIOME_NONE, BIOME_MEGA_TAIGA],
    [BIOME_SUNFLOWER_PLAINS, BIOME_NONE, BIOME_NONE, BIOME_BIRCH_FOREST_M, BIOME_NONE],
    [BIOME_NONE, BIOME_NONE, BIOME_PLAINS, BIOME_JUNGLE_EDGE, BIOME_BAMBOO_JUNGLE],
    [BIOME_NONE, BIOME_NONE, BIOME_NONE, BIOME_NONE, BIOME_NONE],
];
const PLATEAUS_TABLE: [[u8; 5]; 5] = [
    [BIOME_ICE_PLAINS, BIOME_ICE_PLAINS, BIOME_ICE_PLAINS, BIOME_COLD_TAIGA, BIOME_COLD_TAIGA],
    [BIOME_MEADOW, BIOME_MEADOW, BIOME_FOREST, BIOME_TAIGA, BIOME_MEGA_SPRUCE_TAIGA],
    [BIOME_MEADOW, BIOME_MEADOW, BIOME_MEADOW, BIOME_MEADOW, BIOME_PALE_GARDEN],
    [BIOME_SAVANNA_PLATEAU, BIOME_SAVANNA_PLATEAU, BIOME_FOREST, BIOME_FOREST, BIOME_JUNGLE],
    [BIOME_MESA, BIOME_MESA, BIOME_MESA, BIOME_MESA_PLATEAU_F, BIOME_MESA_PLATEAU_F],
];
const PLATEAU_VARIANTS_TABLE: [[u8; 5]; 5] = [
    [BIOME_ICE_PLAINS_SPIKES, BIOME_NONE, BIOME_NONE, BIOME_NONE, BIOME_NONE],
    [BIOME_CHERRY_GROVE, BIOME_NONE, BIOME_MEADOW, BIOME_MEADOW, BIOME_MEGA_TAIGA],
    [BIOME_CHERRY_GROVE, BIOME_CHERRY_GROVE, BIOME_FOREST, BIOME_BIRCH_FOREST, BIOME_NONE],
    [BIOME_NONE, BIOME_NONE, BIOME_NONE, BIOME_NONE, BIOME_NONE],
    [BIOME_MESA_BRYCE, BIOME_MESA_BRYCE, BIOME_NONE, BIOME_NONE, BIOME_NONE],
];

#[inline(always)]
fn fade_d(t: f64) -> f64 {
    t * t * t * (t * (t * 6.0 - 15.0) + 10.0)
}

#[inline(always)]
fn sample_improved_d_xz(
    perms512: &[u8],
    x_coord: f64,
    y_coord: f64,
    z_coord: f64,
    mut x: f64,
    mut z: f64,
) -> f64 {
    x += x_coord;
    z += z_coord;
    let ix = x.floor() as i32;
    let iy = y_coord.floor() as i32;
    let iz = z.floor() as i32;
    x -= ix as f64;
    let y = y_coord - (iy as f64);
    z -= iz as f64;
    let ix_m = (ix & 255) as usize;
    let iy_m = (iy & 255) as usize;
    let iz_m = (iz & 255) as usize;
    unsafe {
        let a = (*perms512.get_unchecked(ix_m) as usize) + iy_m;
        let b = (*perms512.get_unchecked(ix_m + 1) as usize) + iy_m;
        let aa = (*perms512.get_unchecked(a) as usize) + iz_m;
        let ab = (*perms512.get_unchecked(a + 1) as usize) + iz_m;
        let ba = (*perms512.get_unchecked(b) as usize) + iz_m;
        let bb = (*perms512.get_unchecked(b + 1) as usize) + iz_m;
        let u = fade_d(x);
        let v = fade_d(y);
        let w = fade_d(z);
        let near = lerp(
            v,
            lerp(
                u,
                grad3(*perms512.get_unchecked(aa) as i32, x, y, z),
                grad3(*perms512.get_unchecked(ba) as i32, x - 1.0, y, z),
            ),
            lerp(
                u,
                grad3(*perms512.get_unchecked(ab) as i32, x, y - 1.0, z),
                grad3(*perms512.get_unchecked(bb) as i32, x - 1.0, y - 1.0, z),
            ),
        );
        let far = lerp(
            v,
            lerp(
                u,
                grad3(*perms512.get_unchecked(aa + 1) as i32, x, y, z - 1.0),
                grad3(*perms512.get_unchecked(ba + 1) as i32, x - 1.0, y, z - 1.0),
            ),
            lerp(
                u,
                grad3(*perms512.get_unchecked(ab + 1) as i32, x, y - 1.0, z - 1.0),
                grad3(*perms512.get_unchecked(bb + 1) as i32, x - 1.0, y - 1.0, z - 1.0),
            ),
        );
        lerp(w, near, far)
    }
}

/// Evaluates a packed `ClimateNoise` with `oct_count` active octave pairs:
/// - `perms`: `oct_count * 1024` `u8` (`first[512]` followed by `second[512]` per active octave)
/// - `params`: `oct_count * 8` `f64` (`[scale, weight, fx, fy, fz, sx, sy, sz]` per active octave)
#[inline]
fn sample_climate_noise(perms: &[u8], params: &[f64], oct_count: usize, x: f64, z: f64) -> f64 {
    let mut result = 0.0f64;
    for k in 0..oct_count {
        let p_base = k * 8;
        let perm_base = k * 1024;
        let scale = params[p_base];
        let weight = params[p_base + 1];
        let sx = x * scale;
        let sz = z * scale;
        let n1 = sample_improved_d_xz(
            &perms[perm_base..perm_base + 512],
            params[p_base + 2],
            params[p_base + 3],
            params[p_base + 4],
            sx,
            sz,
        );
        let n2 = sample_improved_d_xz(
            &perms[perm_base + 512..perm_base + 1024],
            params[p_base + 5],
            params[p_base + 6],
            params[p_base + 7],
            sx * CLIMATE_SECOND_SCALE,
            sz * CLIMATE_SECOND_SCALE,
        );
        result += weight * (n1 + n2);
    }
    result
}

#[inline(always)]
fn climate_band(value: f64, boundaries: &[f64]) -> usize {
    let mut i = 0usize;
    while i < boundaries.len() && value >= boundaries[i] {
        i += 1;
    }
    i
}

#[inline(always)]
fn smooth_step_d(low: f64, high: f64, value: f64) -> f64 {
    let raw = (value - low) / (high - low);
    let t = if raw < 0.0 {
        0.0
    } else if raw > 1.0 {
        1.0
    } else {
        raw
    };
    t * t * (3.0 - 2.0 * t)
}

#[derive(Clone, Copy)]
struct OverworldColumnSample {
    surface: u8,
    temperature: f64,
    humidity: f64,
    continentalness: f64,
    erosion: f64,
    weirdness: f64,
    terrain_y: f64,
}

impl OverworldColumnSample {
    #[inline]
    fn sample(
        all_perms: &[u8],
        all_params: &[f64],
        biome_mods768: &[f32],
        sea_height: i32,
        block_x: i32,
        block_z: i32,
    ) -> Self {
        // Offsets in active-octave units:
        // shift: 0..3, temp: 3..5, hum: 5..7, cont: 7..16, eros: 16..20, weird: 20..23
        let sx = (block_x as f64) * 0.25;
        let sz = (block_z as f64) * 0.25;
        let shift_x = sample_climate_noise(&all_perms[0..3 * 1024], &all_params[0..3 * 8], 3, sx, sz);
        let shift_z = sample_climate_noise(&all_perms[0..3 * 1024], &all_params[0..3 * 8], 3, sz, -sx);
        let cx = sx + 4.0 * shift_x;
        let cz = sz + 4.0 * shift_z;

        let temperature =
            sample_climate_noise(&all_perms[3 * 1024..5 * 1024], &all_params[3 * 8..5 * 8], 2, cx, cz);
        let humidity =
            sample_climate_noise(&all_perms[5 * 1024..7 * 1024], &all_params[5 * 8..7 * 8], 2, cx, cz);
        let continentalness =
            sample_climate_noise(&all_perms[7 * 1024..16 * 1024], &all_params[7 * 8..16 * 8], 9, cx, cz);
        let erosion =
            sample_climate_noise(&all_perms[16 * 1024..20 * 1024], &all_params[16 * 8..20 * 8], 4, cx, cz);
        let weirdness =
            sample_climate_noise(&all_perms[20 * 1024..23 * 1024], &all_params[20 * 8..23 * 8], 3, cx, cz);

        let tb = climate_band(temperature, &TEMPERATURE_BANDS);
        let hb = climate_band(humidity, &HUMIDITY_BANDS);
        let eb = climate_band(erosion, &EROSION_BANDS);
        let variant = weirdness > -0.05;

        let surface = select_overworld_surface(continentalness, weirdness, tb, hb, eb, variant);
        let offset = compute_terrain_offset(continentalness, erosion, weirdness);
        let delta_bh = biome_mods768[(surface as usize) * 3];
        let terrain_y = (sea_height as f64) + offset + ((17.0f32 * delta_bh) as f64);

        Self {
            surface,
            temperature,
            humidity,
            continentalness,
            erosion,
            weirdness,
            terrain_y,
        }
    }
}

#[inline]
fn compute_terrain_offset(continentalness: f64, erosion: f64, weirdness: f64) -> f64 {
    let mut sea_floor = lerp(smooth_step_d(-0.51, -0.44, continentalness), -28.0, -16.0);
    sea_floor = lerp(smooth_step_d(-1.1, -1.02, continentalness), 8.0, sea_floor);
    let land = smooth_step_d(-0.21, -0.135, continentalness);
    if land == 0.0 {
        sea_floor
    } else {
        lerp(land, sea_floor, compute_land_height(continentalness, erosion, weirdness))
    }
}

#[inline]
fn compute_land_height(continentalness: f64, erosion: f64, weirdness: f64) -> f64 {
    let ridge = 1.0 - 3.0 * (weirdness.abs() - (2.0 / 3.0)).abs();
    let inland = smooth_step_d(-0.16, 0.30, continentalness);
    let hills = smooth_step_d(-0.4, 0.9, ridge);
    let mut plains = 4.0 + 8.0 * hills;
    let windswept = smooth_step_d(0.4, 0.45, erosion) * (1.0 - smooth_step_d(0.55, 0.6, erosion));
    plains += 15.0 * windswept * inland * smooth_step_d(-0.5, 0.0, ridge);

    let plateau_erosion = smooth_step_d(-0.35, -0.1, erosion);
    let plateau = lerp(plateau_erosion, 1.0, smooth_step_d(-0.1, 0.5, ridge));
    let uplands = plains + 44.0 * inland * plateau;
    let peak = 14.0 + 85.0 * inland + 46.0 * (1.0 - smooth_step_d(-0.85, -0.5, erosion));
    let mountains = lerp(smooth_step_d(-0.45, 1.0, ridge), plains, peak);
    let highlands = lerp(smooth_step_d(-0.5, -0.32, erosion), mountains, uplands);
    let mut height = lerp(smooth_step_d(-0.1, 0.2, erosion), highlands, plains);

    let valley = inland * (1.0 - plateau_erosion);
    let mut river = 1.0 - smooth_step_d(0.0, 0.13 + 0.05 * valley, weirdness.abs());
    river *= 1.0 - smooth_step_d(-0.04, 0.12, continentalness) * (1.0 - smooth_step_d(-0.465, -0.355, erosion));
    height = lerp(river, height, -10.0 - 11.0 * valley);
    lerp(smooth_step_d(0.55, 0.68, erosion), height, 1.0 + 8.0 * hills)
}

#[inline]
fn select_overworld_surface(
    continentalness: f64,
    weirdness: f64,
    tb: usize,
    hb: usize,
    eb: usize,
    variant: bool,
) -> u8 {
    #[inline(always)]
    fn swamp(tb: usize) -> u8 {
        if tb >= 3 { BIOME_MANGROVE_SWAMP } else { BIOME_SWAMP }
    }
    #[inline(always)]
    fn middle(tb: usize, hb: usize, variant: bool) -> u8 {
        let alt = MIDDLE_VARIANTS_TABLE[tb][hb];
        if variant && alt != BIOME_NONE {
            alt
        } else {
            MIDDLE_TABLE[tb][hb]
        }
    }
    #[inline(always)]
    fn inland(tb: usize, hb: usize, variant: bool) -> u8 {
        if tb != 4 {
            return middle(tb, hb, variant);
        }
        if hb >= 3 {
            return BIOME_MESA_PLATEAU_F;
        }
        if variant && hb < 2 {
            BIOME_MESA_BRYCE
        } else {
            BIOME_MESA
        }
    }
    #[inline(always)]
    fn plateau(tb: usize, hb: usize, variant: bool) -> u8 {
        let alt = PLATEAU_VARIANTS_TABLE[tb][hb];
        if variant && alt != BIOME_NONE {
            alt
        } else {
            PLATEAUS_TABLE[tb][hb]
        }
    }
    #[inline(always)]
    fn peak_biome(tb: usize, hb: usize, variant: bool) -> u8 {
        if tb <= 2 {
            if variant { BIOME_FROZEN_PEAKS } else { BIOME_JAGGED_PEAKS }
        } else if tb == 3 {
            BIOME_STONY_PEAKS
        } else {
            inland(tb, hb, variant)
        }
    }
    #[inline(always)]
    fn slope(tb: usize, hb: usize, variant: bool) -> u8 {
        if tb >= 3 {
            plateau(tb, hb, variant)
        } else if hb <= 1 {
            BIOME_SNOWY_SLOPES
        } else {
            BIOME_GROVE
        }
    }
    #[inline(always)]
    fn windswept(tb: usize, hb: usize, variant: bool, fallback: u8) -> u8 {
        if variant && tb > 1 && hb < 4 {
            BIOME_SAVANNA_M
        } else {
            fallback
        }
    }
    #[inline(always)]
    fn hills(tb: usize, hb: usize, variant: bool) -> u8 {
        if tb >= 3 {
            return middle(tb, hb, variant);
        }
        if hb >= 3 {
            return BIOME_EXTREME_HILLS_PLUS;
        }
        if tb < 2 && hb < 2 {
            BIOME_EXTREME_HILLS_M
        } else {
            BIOME_EXTREME_HILLS
        }
    }
    #[inline(always)]
    fn lowlands(low: bool, continentalness: f64, tb: usize, hb: usize, eb: usize, variant: bool) -> u8 {
        if continentalness < -0.11 {
            if eb <= 2 {
                return BIOME_STONE_BEACH;
            }
            if eb == 5 && variant {
                return windswept(tb, hb, variant, middle(tb, hb, variant));
            }
            if low || (!variant && eb >= 4) {
                if tb == 0 {
                    return BIOME_COLD_BEACH;
                }
                return if tb == 4 { BIOME_DESERT } else { BIOME_BEACH };
            }
            return middle(tb, hb, variant);
        }
        if eb == 6 && tb != 0 {
            return swamp(tb);
        }
        if eb == 5 {
            if continentalness < 0.03 {
                return windswept(tb, hb, variant, middle(tb, hb, variant));
            }
            return if low { middle(tb, hb, variant) } else { hills(tb, hb, variant) };
        }
        if eb >= 4 {
            return middle(tb, hb, variant);
        }
        if !low && eb == 0 {
            return slope(tb, hb, variant);
        }
        if eb <= 1 && tb == 0 && (!low || continentalness >= 0.03) {
            return slope(tb, hb, variant);
        }
        if !low && eb <= 2 && continentalness >= 0.3 {
            return plateau(tb, hb, variant);
        }
        if eb <= 1 || continentalness >= 0.03 {
            inland(tb, hb, variant)
        } else {
            middle(tb, hb, variant)
        }
    }
    #[inline(always)]
    fn highlands(peak: bool, continentalness: f64, tb: usize, hb: usize, eb: usize, variant: bool) -> u8 {
        if eb == 5 {
            if continentalness >= 0.03 {
                return hills(tb, hb, variant);
            }
            let base = if peak { hills(tb, hb, variant) } else { middle(tb, hb, variant) };
            return windswept(tb, hb, variant, base);
        }
        if eb >= 4 {
            return middle(tb, hb, variant);
        }
        if eb >= 2 {
            if continentalness < 0.03 {
                return middle(tb, hb, variant);
            }
            return if eb == 2 || continentalness >= 0.3 {
                plateau(tb, hb, variant)
            } else {
                inland(tb, hb, variant)
            };
        }
        if !peak && continentalness < -0.11 {
            return middle(tb, hb, variant);
        }
        if eb == 0 {
            return if peak || continentalness >= 0.03 {
                peak_biome(tb, hb, variant)
            } else {
                slope(tb, hb, variant)
            };
        }
        if continentalness >= 0.03 {
            return if peak {
                peak_biome(tb, hb, variant)
            } else {
                slope(tb, hb, variant)
            };
        }
        if tb == 0 {
            slope(tb, hb, variant)
        } else {
            inland(tb, hb, variant)
        }
    }

    if continentalness < -1.05 {
        return BIOME_MUSHROOM_ISLAND;
    }
    if continentalness < -0.455 {
        return DEEP_OCEANS_TABLE[tb];
    }
    if continentalness < -0.19 {
        return OCEANS_TABLE[tb];
    }
    let abs_w = weirdness.abs();
    if abs_w < 0.05 {
        if eb <= 1 && continentalness >= 0.03 {
            return inland(tb, hb, variant);
        }
        if eb == 6 && continentalness >= -0.11 && tb != 0 {
            return swamp(tb);
        }
        return if tb == 0 { BIOME_FROZEN_RIVER } else { BIOME_RIVER };
    }
    if abs_w < 0.26666667 {
        return lowlands(true, continentalness, tb, hb, eb, variant);
    }
    if abs_w < 0.4 || abs_w >= 0.93333333 {
        return lowlands(false, continentalness, tb, hb, eb, variant);
    }
    highlands((0.56666667..0.76666667).contains(&abs_w), continentalness, tb, hb, eb, variant)
}

#[derive(Clone, Copy)]
struct OverworldCavesColumn {
    reference_y: f64,
    nearest: u8,
    cave_distance: f64,
    surface_distance: f64,
    deep_dark_distance: f64,
}

#[inline(always)]
fn distance_squared_d(value: f64, min: f64, max: f64) -> f64 {
    let a = min - value;
    let b = value - max;
    let m = if a > b { a } else { b };
    let delta = if m > 0.0 { m } else { 0.0 };
    delta * delta
}

impl OverworldCavesColumn {
    #[inline]
    fn new(col: &OverworldColumnSample) -> Self {
        let temperature = distance_squared_d(col.temperature, -1.0, 1.0);
        let humidity = distance_squared_d(col.humidity, -1.0, 1.0);
        let continentalness = distance_squared_d(col.continentalness, -1.0, 1.0);
        let erosion = distance_squared_d(col.erosion, -1.0, 1.0);
        let weirdness = distance_squared_d(col.weirdness, -1.0, 1.0);

        let surface_distance = temperature
            + humidity
            + erosion
            + weirdness
            + distance_squared_d(col.continentalness, -1.2, 1.0);
        let deep_dark_distance = temperature
            + humidity
            + continentalness
            + weirdness
            + distance_squared_d(col.erosion, -1.0, -0.375);

        let dry = distance_squared_d(col.humidity, -1.0, 0.7);
        let dripstone =
            temperature + dry + erosion + weirdness + distance_squared_d(col.continentalness, 0.8, 1.0);
        let lush =
            temperature + continentalness + erosion + weirdness + distance_squared_d(col.humidity, 0.7, 1.0);
        let sulfur = temperature
            + dry
            + distance_squared_d(col.continentalness, -0.19, 0.55)
            + distance_squared_d(col.erosion, 0.45, 1.0)
            + distance_squared_d(col.weirdness, -1.1, -0.85);
        let ice = dry
            + erosion
            + distance_squared_d(col.temperature, -1.0, -0.8)
            + distance_squared_d(col.continentalness, -1.05, -0.19)
            + distance_squared_d(col.weirdness, 0.5, 1.1);

        let m1 = if dripstone < lush { dripstone } else { lush };
        let m2 = if sulfur < ice { sulfur } else { ice };
        let cave_distance = if m1 < m2 { m1 } else { m2 };
        let nearest = if cave_distance == dripstone {
            BIOME_DRIPSTONE_CAVES
        } else if cave_distance == lush {
            BIOME_LUSH_CAVES
        } else if cave_distance == sulfur {
            BIOME_SULFUR_CAVES
        } else {
            BIOME_ICE_CAVES
        };

        Self {
            reference_y: col.terrain_y,
            nearest,
            cave_distance,
            surface_distance,
            deep_dark_distance,
        }
    }

    #[inline(always)]
    fn at(&self, y: i32, surface_fallback: u8) -> u8 {
        let depth = (self.reference_y - (y as f64)) / 128.0;
        let d0 = depth * depth;
        let d1 = (depth - 1.0) * (depth - 1.0);
        let surface = self.surface_distance + if d0 < d1 { d0 } else { d1 };
        let cave = self.cave_distance + distance_squared_d(depth, 0.2, 0.9);
        let bottom = self.deep_dark_distance + (depth - 1.1) * (depth - 1.1);
        if bottom < surface && bottom < cave {
            return BIOME_DEEP_DARK;
        }
        if cave < surface {
            self.nearest
        } else {
            surface_fallback
        }
    }
}

ffi_export! { -1;
/// Evaluates `OverworldClimate` + `BiomeSelector.sampleTerrain` across the `9x9 = 81` density grid
/// (`6,804` 3D Perlin octaves) in one FFM call (`0-ULP` parity with Java).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_worldgen_overworld_climate_samples(
    grid_x: i32,
    grid_z: i32,
    sea_height: i32,
    climate_perms_ptr: *const u8,
    climate_params_ptr: *const f64,
    biome_mods768_ptr: *const f32,
    out_samples162_ptr: *mut f32,
) -> i32 {
    if climate_perms_ptr.is_null()
        || climate_params_ptr.is_null()
        || biome_mods768_ptr.is_null()
        || out_samples162_ptr.is_null()
    {
        return -1;
    }
    let perms =
        unsafe { std::slice::from_raw_parts(climate_perms_ptr, OVERWORLD_CLIMATE_TOTAL_OCTAVES * 1024) };
    let params =
        unsafe { std::slice::from_raw_parts(climate_params_ptr, OVERWORLD_CLIMATE_TOTAL_OCTAVES * 8) };
    let mods = unsafe { std::slice::from_raw_parts(biome_mods768_ptr, 256 * 3) };
    let out = unsafe { std::slice::from_raw_parts_mut(out_samples162_ptr, 162) };

    for i in 0..81usize {
        let wx = (grid_x.wrapping_add((i / 9) as i32).wrapping_sub(2)).wrapping_mul(4);
        let wz = (grid_z.wrapping_add((i % 9) as i32).wrapping_sub(2)).wrapping_mul(4);
        let col = OverworldColumnSample::sample(perms, params, mods, sea_height, wx, wz);
        let m_base = (col.surface as usize) * 3;
        let cur_var = mods[m_base + 1];
        let init_var = mods[m_base + 2];
        let elevation = (col.terrain_y - (sea_height as f64)) as f32;
        let variation = if cur_var == init_var {
            let scaled = elevation / 85.0f32;
            let clamped = if scaled < 0.0f32 {
                0.0f32
            } else if scaled > 1.0f32 {
                1.0f32
            } else {
                scaled
            };
            0.12f32 + 0.12f32 * clamped
        } else {
            cur_var
        };
        out[i * 2] = elevation / 17.0f32;
        out[i * 2 + 1] = variation;
    }
    0
}
}

#[inline]
fn select_storage_bits(pal_len: usize) -> (i32, usize, usize) {
    if pal_len <= 1 {
        (0, 0, 0)
    } else if pal_len <= 2 {
        (1, 32, 128)
    } else if pal_len <= 4 {
        (2, 16, 256)
    } else if pal_len <= 8 {
        (3, 10, 410)
    } else if pal_len <= 16 {
        (4, 8, 512)
    } else if pal_len <= 32 {
        (5, 6, 683)
    } else if pal_len <= 64 {
        (6, 5, 820)
    } else {
        (8, 4, 1024)
    }
}

#[inline]
fn pack_cells_u8_to_words(cells4096: &[u8; 4096], bits: i32, epw: usize, word_count: usize, dst: &mut [u32]) {
    let bits_u = bits as u32;
    let mut cell = 0usize;
    for w in dst.iter_mut().take(word_count) {
        let mut acc = 0u32;
        let rem = (4096 - cell).min(epw);
        for s in 0..rem {
            acc |= (cells4096[cell + s] as u32) << ((s as u32) * bits_u);
        }
        *w = acc;
        cell += rem;
    }
}

ffi_export! { -1;
/// Fused whole-chunk `BiomeSelector.fillBiomes` (`OverworldClimate` 256 columns + 3D `Caves` across
/// `sec_count` sections, `21,504` Perlin octaves + up to `98,304` 3D biome cells packed directly into
/// `PalettedBlockStorage` bit-array words, palettes, and `-1` sparse `COPY_LAST_MARKER` descriptors).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_worldgen_overworld_biomes_3d(
    base_x: i32,
    base_z: i32,
    sea_height: i32,
    min_y: i32,
    sec_offset: i32,
    sec_count: i32,
    climate_perms_ptr: *const u8,
    climate_params_ptr: *const f64,
    biome_mods768_ptr: *const f32,
    max_cave_y256_ptr: *const i32,
    out_surface256_ptr: *mut u8,
    out_sec_desc_ptr: *mut i32,
    out_words_ptr: *mut u32,
    out_words_cap: i32,
    out_pal_ptr: *mut i32,
    out_pal_cap: i32,
) -> i32 {
    if climate_perms_ptr.is_null()
        || climate_params_ptr.is_null()
        || biome_mods768_ptr.is_null()
        || out_surface256_ptr.is_null()
        || sec_count < 0
        || sec_count > 32
    {
        return -1;
    }
    if sec_count > 0
        && (max_cave_y256_ptr.is_null()
            || out_sec_desc_ptr.is_null()
            || out_words_cap < 0
            || out_pal_cap < 0
            || (out_words_cap > 0 && out_words_ptr.is_null())
            || (out_pal_cap > 0 && out_pal_ptr.is_null()))
    {
        return -1;
    }

    let perms =
        unsafe { std::slice::from_raw_parts(climate_perms_ptr, OVERWORLD_CLIMATE_TOTAL_OCTAVES * 1024) };
    let params =
        unsafe { std::slice::from_raw_parts(climate_params_ptr, OVERWORLD_CLIMATE_TOTAL_OCTAVES * 8) };
    let mods = unsafe { std::slice::from_raw_parts(biome_mods768_ptr, 256 * 3) };
    let out_surface = unsafe { std::slice::from_raw_parts_mut(out_surface256_ptr, 256) };

    let mut caves_cols = [OverworldCavesColumn {
        reference_y: 0.0,
        nearest: 0,
        cave_distance: 0.0,
        surface_distance: 0.0,
        deep_dark_distance: 0.0,
    }; 256];

    let need_3d = sec_count > 0;
    for i in 0..256usize {
        let wx = base_x | ((i >> 4) as i32);
        let wz = base_z | ((i & 15) as i32);
        let col = OverworldColumnSample::sample(perms, params, mods, sea_height, wx, wz);
        out_surface[i] = col.surface;
        if need_3d {
            caves_cols[i] = OverworldCavesColumn::new(&col);
        }
    }

    if !need_3d {
        return 0;
    }

    let sc = sec_count as usize;
    let max_cave_y = unsafe { std::slice::from_raw_parts(max_cave_y256_ptr, 256) };
    let out_desc = unsafe { std::slice::from_raw_parts_mut(out_sec_desc_ptr, sc * 5) };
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

    let global_max_cy = max_cave_y.iter().copied().max().unwrap_or(min_y.saturating_sub(1));
    let mut prev_ids = [0u8; 4096];
    let mut cur_ids = [0u8; 4096];
    let mut cur_slots = [0u8; 4096];
    let mut words_pos = 0usize;
    let mut pal_pos = 0usize;
    let mut prev_was_all_surface = false;

    for s in 0..sc {
        let sec_y_base = ((s as i32) - sec_offset) * 16;
        let sec_all_surface = sec_y_base > global_max_cy || sec_y_base + 15 < min_y;
        if sec_all_surface && s > 0 && prev_was_all_surface {
            out_desc[s * 5] = -1;
            out_desc[s * 5 + 1] = 0;
            out_desc[s * 5 + 2] = 0;
            out_desc[s * 5 + 3] = 0;
            out_desc[s * 5 + 4] = 0;
            continue;
        }
        if sec_all_surface {
            for col in 0..256usize {
                let surf = out_surface[col];
                let col_base = col << 4;
                cur_ids[col_base..col_base + 16].fill(surf);
            }
        } else {
            for col in 0..256usize {
                let surf = out_surface[col];
                let max_cy = max_cave_y[col];
                let col_base = col << 4;
                if sec_y_base > max_cy {
                    cur_ids[col_base..col_base + 16].fill(surf);
                } else {
                    let cave_col = &caves_cols[col];
                    for dy in 0..16usize {
                        let y = sec_y_base + (dy as i32);
                        cur_ids[col_base + dy] = if y >= min_y && y <= max_cy {
                            cave_col.at(y, surf)
                        } else {
                            surf
                        };
                    }
                }
            }
        }

        if s > 0 && cur_ids == prev_ids {
            prev_was_all_surface = sec_all_surface;
            out_desc[s * 5] = -1;
            out_desc[s * 5 + 1] = 0;
            out_desc[s * 5 + 2] = 0;
            out_desc[s * 5 + 3] = 0;
            out_desc[s * 5 + 4] = 0;
            continue;
        }
        prev_ids.copy_from_slice(&cur_ids);
        prev_was_all_surface = sec_all_surface;

        let mut lut = [-1i16; 256];
        let mut local_pal = [0i32; 256];
        let mut pal_len = 0usize;
        for idx in 0..4096usize {
            let bid = cur_ids[idx] as usize;
            let mut slot = lut[bid];
            if slot < 0 {
                slot = pal_len as i16;
                lut[bid] = slot;
                local_pal[pal_len] = bid as i32;
                pal_len += 1;
            }
            cur_slots[idx] = slot as u8;
        }

        let (bits, epw, word_count) = select_storage_bits(pal_len);
        if words_pos + word_count > out_words.len() || pal_pos + pal_len > out_pal.len() {
            return -2;
        }
        if word_count > 0 {
            pack_cells_u8_to_words(
                &cur_slots,
                bits,
                epw,
                word_count,
                &mut out_words[words_pos..words_pos + word_count],
            );
        }
        out_pal[pal_pos..pal_pos + pal_len].copy_from_slice(&local_pal[..pal_len]);

        out_desc[s * 5] = bits;
        out_desc[s * 5 + 1] = words_pos as i32;
        out_desc[s * 5 + 2] = word_count as i32;
        out_desc[s * 5 + 3] = pal_pos as i32;
        out_desc[s * 5 + 4] = pal_len as i32;
        words_pos += word_count;
        pal_pos += pal_len;
    }

    0
}
}

// ---------- PopulatorCaves (exact java.util.Random + MathHelper.SIN_TABLE) ----------

const JAVA_LCG_MULT: u64 = 0x5DEECE66D;
const JAVA_LCG_ADD: u64 = 0xB;
const JAVA_LCG_MASK: u64 = (1u64 << 48) - 1;

#[derive(Clone, Copy)]
struct JavaRandom {
    state: u64,
}

impl JavaRandom {
    #[inline(always)]
    fn new(seed: i64) -> Self {
        Self {
            state: ((seed as u64) ^ JAVA_LCG_MULT) & JAVA_LCG_MASK,
        }
    }

    #[inline(always)]
    fn set_seed(&mut self, seed: i64) {
        self.state = ((seed as u64) ^ JAVA_LCG_MULT) & JAVA_LCG_MASK;
    }

    #[inline(always)]
    fn next(&mut self, bits: u32) -> i32 {
        self.state = (self.state.wrapping_mul(JAVA_LCG_MULT).wrapping_add(JAVA_LCG_ADD)) & JAVA_LCG_MASK;
        (self.state >> (48 - bits)) as i32
    }

    #[inline(always)]
    fn next_long(&mut self) -> i64 {
        ((self.next(32) as i64) << 32).wrapping_add(self.next(32) as i64)
    }

    #[inline(always)]
    fn next_float(&mut self) -> f32 {
        (self.next(24) as f32) / 16_777_216.0f32
    }

    #[inline(always)]
    fn next_int(&mut self, bound: i32) -> i32 {
        if bound <= 0 {
            return 0;
        }
        if (bound & -bound) == bound {
            return (((bound as i64).wrapping_mul(self.next(31) as i64)) >> 31) as i32;
        }
        loop {
            let bits = self.next(31);
            let val = bits % bound;
            if bits.wrapping_sub(val).wrapping_add(bound - 1) >= 0 {
                return val;
            }
        }
    }
}

#[inline(always)]
fn math_helper_sin(sin_table: &[f32; 65536], f: f32) -> f32 {
    let idx = ((f * 10430.378f32) as i32) as usize & 0xFFFF;
    sin_table[idx]
}

#[inline(always)]
fn math_helper_cos(sin_table: &[f32; 65536], f: f32) -> f32 {
    let idx = ((f * 10430.378f32 + 16384.0f32) as i32) as usize & 0xFFFF;
    sin_table[idx]
}

// Biome descriptor flags for `nukkit_worldgen_carve_caves`:
pub const CAVE_BIOME_FLAG_CAVE_FLOOR: u32 = 0x8000_0000;
pub const CAVE_BIOME_FLAG_COVERED_STATIC: u32 = 0x4000_0000;
pub const CAVE_BIOME_FLAG_COVERED_XZ_LUT: u32 = 0x2000_0000;
pub const CAVE_BIOME_FLAG_COVERED_MESA_DYN: u32 = 0x1000_0000;
pub const CAVE_CELL_DYNAMIC_SURFACE_BIT: u32 = 0x8000_0000;

const BLOCK_DATA_BITS: u32 = 13;
const BLOCK_ID_AIR: i32 = 0;
const BLOCK_ID_STONE: i32 = 1;
const BLOCK_ID_GRASS: i32 = 2;
const BLOCK_ID_DIRT: i32 = 3;
const BLOCK_ID_BEDROCK: i32 = 7;
const BLOCK_ID_WATER: i32 = 8;
const BLOCK_ID_STILL_WATER: i32 = 9;
const BLOCK_ID_LAVA: i32 = 10;
const BLOCK_ID_NETHERRACK: i32 = 87;
const BLOCK_ID_SOUL_SAND: i32 = 88;
const BLOCK_ID_MYCELIUM: i32 = 110;
const BLOCK_ID_HARDENED_CLAY: u32 = 172;
const BLOCK_ID_CRIMSON_NYLIUM: i32 = 487;
const BLOCK_ID_WARPED_NYLIUM: i32 = 488;
const BLOCK_ID_BASALT: i32 = 489;
const BLOCK_ID_DEEPSLATE: i32 = 633;

struct CaveCarveCtx<'a> {
    target_cx: i32,
    target_cz: i32,
    bedrock_layer: i32,
    check_area_size: i32,
    world_height_cap: i32,
    y_base: i32,
    y_len: i32,
    sin_table: &'a [f32; 65536],
    biome_info256: &'a [u32; 256],
    xz_luts: &'a [u32],
    biomes: &'a [u8],
    cells: &'a mut [u32],
    dirty_bits: &'a mut [u64],
    out_dirty: &'a mut [i32],
    dirty_count: usize,
    overflowed: bool,
}

impl<'a> CaveCarveCtx<'a> {
    #[inline(always)]
    fn cell_index(&self, x: i32, y: i32, z: i32) -> Option<usize> {
        let dy = y.checked_sub(self.y_base)?;
        if dy < 0 || dy >= self.y_len {
            None
        } else {
            Some(((dy as usize) << 8) | ((x as usize) << 4) | (z as usize))
        }
    }

    #[inline(always)]
    fn get_block_id(&self, x: i32, y: i32, z: i32) -> i32 {
        match self.cell_index(x, y, z) {
            Some(idx) => ((self.cells[idx] & 0x7FFF_FFFF) >> BLOCK_DATA_BITS) as i32,
            None => BLOCK_ID_AIR,
        }
    }

    #[inline(always)]
    fn get_biome_id(&self, x: i32, y: i32, z: i32) -> usize {
        if self.y_len <= 0 {
            return 0;
        }
        let clamped_dy = y.saturating_sub(self.y_base).clamp(0, self.y_len - 1) as usize;
        self.biomes[(clamped_dy << 8) | ((x as usize) << 4) | (z as usize)] as usize
    }

    #[inline(always)]
    fn set_full_cell(&mut self, x: i32, y: i32, z: i32, val: u32) {
        let Some(idx) = self.cell_index(x, y, z) else {
            return;
        };
        self.cells[idx] = val;
        let word = idx >> 6;
        let bit = 1u64 << (idx & 63);
        if (self.dirty_bits[word] & bit) == 0 {
            self.dirty_bits[word] |= bit;
            if self.dirty_count < self.out_dirty.len() {
                self.out_dirty[self.dirty_count] = idx as i32;
                self.dirty_count += 1;
            } else {
                self.overflowed = true;
            }
        }
    }

    fn touches_water(&self, min_x: i32, min_y: i32, min_z: i32, max_x: i32, max_y: i32, max_z: i32) -> bool {
        let depth = max_z - min_z;
        let columns = (max_x - min_x) * depth;
        for i in 0..columns {
            let x = min_x + i / depth;
            let z = min_z + i % depth;
            let side = x == min_x || x == max_x - 1 || z == min_z || z == max_z - 1;
            let mut y = max_y + 1;
            while y >= min_y - 1 {
                let block = self.get_block_id(x, y, z);
                if block == BLOCK_ID_WATER || block == BLOCK_ID_STILL_WATER {
                    return true;
                }
                if !side && y > min_y - 1 {
                    y = min_y;
                }
                y -= 1;
            }
        }
        false
    }

    fn cover_floor(&mut self, x: i32, y: i32, z: i32, grass_found: bool) {
        let material = self.get_block_id(x, y, z);
        let biome_id = self.get_biome_id(x, y, z);
        let info = self.biome_info256[biome_id];
        let is_covered = (info
            & (CAVE_BIOME_FLAG_COVERED_STATIC
                | CAVE_BIOME_FLAG_COVERED_XZ_LUT
                | CAVE_BIOME_FLAG_COVERED_MESA_DYN))
            != 0;
        if grass_found && material == BLOCK_ID_DIRT && is_covered {
            let full_val = if (info & CAVE_BIOME_FLAG_COVERED_STATIC) != 0 {
                info & 0x00FF_FFFF
            } else if (info & CAVE_BIOME_FLAG_COVERED_XZ_LUT) != 0 {
                let slot = ((info >> 24) & 0x0F) as usize;
                let off = slot * 256 + (((x as usize) << 4) | (z as usize));
                if off < self.xz_luts.len() {
                    self.xz_luts[off] & 0x00FF_FFFF
                } else {
                    (BLOCK_ID_GRASS as u32) << BLOCK_DATA_BITS
                }
            } else {
                CAVE_CELL_DYNAMIC_SURFACE_BIT | (BLOCK_ID_HARDENED_CLAY << BLOCK_DATA_BITS)
            };
            self.set_full_cell(x, y, z, full_val);
            return;
        }
        if material != BLOCK_ID_STONE && material != BLOCK_ID_DEEPSLATE {
            return;
        }
        if (info & CAVE_BIOME_FLAG_CAVE_FLOOR) != 0 {
            self.set_full_cell(x, y, z, info & 0x00FF_FFFF);
        }
    }

    fn carve(&mut self, cx: f64, cy: f64, cz: f64, rx: f64, ry: f64, rz: f64) -> bool {
        let min_x = 0.max(floor_i32(cx - rx) - 1);
        let min_y = (self.bedrock_layer + 1).max(floor_i32(cy - ry).saturating_sub(1));
        let min_z = 0.max(floor_i32(cz - rz) - 1);
        let max_x = 16.min(floor_i32(cx + rx) + 1);
        let max_y = (self.world_height_cap - 8).min(floor_i32(cy + ry).saturating_add(1));
        let max_z = 16.min(floor_i32(cz + rz) + 1);
        if min_x >= max_x || min_z >= max_z {
            return true;
        }
        if self.touches_water(min_x, min_y, min_z, max_x, max_y, max_z) {
            return false;
        }

        let depth = max_z - min_z;
        let columns = (max_x - min_x) * depth;
        for i in 0..columns {
            let x = min_x + i / depth;
            let z = min_z + i % depth;
            let dx = ((x as f64) + 0.5 - cx) / rx;
            let dz = ((z as f64) + 0.5 - cz) / rz;
            if dx * dx + dz * dz >= 1.0 {
                continue;
            }
            let mut floor_y = self.bedrock_layer;
            let mut grass_found = false;
            let mut y = max_y;
            while y > min_y {
                let dy = ((y as f64) - 0.5 - cy) / ry;
                if dy > -0.7 && dx * dx + dy * dy + dz * dz < 1.0 {
                    let biome_id = self.get_biome_id(x, y, z);
                    if self.biome_info256[biome_id] != 0 {
                        let material = self.get_block_id(x, y, z);
                        grass_found |= material == BLOCK_ID_GRASS || material == BLOCK_ID_MYCELIUM;
                        floor_y = y - 1;
                        let carved_id = if floor_y < self.bedrock_layer + 10 {
                            (BLOCK_ID_LAVA as u32) << BLOCK_DATA_BITS
                        } else {
                            0u32
                        };
                        self.set_full_cell(x, y, z, carved_id);
                    }
                }
                y -= 1;
            }
            if floor_y >= self.bedrock_layer + 10 {
                self.cover_floor(x, floor_y, z, grass_found);
            }
        }
        true
    }

    #[allow(clippy::too_many_arguments)]
    fn generate_cave_node(
        &mut self,
        seed: i64,
        mut x: f64,
        mut y: f64,
        mut z: f64,
        radius: f32,
        mut angel_offset: f32,
        mut angel: f32,
        mut angle: i32,
        mut max_angle: i32,
        scale: f64,
    ) {
        let real_x = (self.target_cx.wrapping_shl(4).wrapping_add(8)) as f64;
        let real_z = (self.target_cz.wrapping_shl(4).wrapping_add(8)) as f64;

        let mut f1 = 0.0f32;
        let mut f2 = 0.0f32;
        let mut local_random = JavaRandom::new(seed);

        if max_angle <= 0 {
            let area = (self.check_area_size << 4) - 16;
            if area <= 0 {
                return;
            }
            max_angle = area - local_random.next_int(area >> 2);
            if max_angle <= 0 {
                return;
            }
        }
        let mut is_large_cave = false;
        if angle == -1 {
            angle = max_angle >> 1;
            is_large_cave = true;
        }
        if (max_angle >> 1) <= 0 {
            return;
        }
        let random_angel = local_random.next_int(max_angle >> 1) + (max_angle >> 2);
        let big_angel = local_random.next_int(6) == 0;

        while angle < max_angle {
            let sin_val = math_helper_sin(self.sin_table, (angle as f32) * 3.141593f32 / (max_angle as f32));
            let offset_xz = 1.5f64 + ((sin_val * radius * 1.0f32) as f64);
            let offset_y = offset_xz * scale;

            let cos = math_helper_cos(self.sin_table, angel);
            let sin = math_helper_sin(self.sin_table, angel);
            x += (math_helper_cos(self.sin_table, angel_offset) * cos) as f64;
            y += sin as f64;
            z += (math_helper_sin(self.sin_table, angel_offset) * cos) as f64;

            if big_angel {
                angel *= 0.92f32;
            } else {
                angel *= 0.7f32;
            }
            angel += f2 * 0.1f32;
            angel_offset += f1 * 0.1f32;

            f2 *= 0.9f32;
            f1 *= 0.75f32;
            let r_a1 = local_random.next_float();
            let r_a2 = local_random.next_float();
            let r_a3 = local_random.next_float();
            f2 += (r_a1 - r_a2) * r_a3 * 2.0f32;
            let r_b1 = local_random.next_float();
            let r_b2 = local_random.next_float();
            let r_b3 = local_random.next_float();
            f1 += (r_b1 - r_b2) * r_b3 * 4.0f32;

            if !is_large_cave && angle == random_angel && radius > 1.0f32 && max_angle > 0 {
                let s1 = local_random.next_long();
                let rad1 = local_random.next_float() * 0.5f32 + 0.5f32;
                self.generate_cave_node(
                    s1,
                    x,
                    y,
                    z,
                    rad1,
                    angel_offset - 1.570796f32,
                    angel / 3.0f32,
                    angle,
                    max_angle,
                    1.0f64,
                );
                let s2 = local_random.next_long();
                let rad2 = local_random.next_float() * 0.5f32 + 0.5f32;
                self.generate_cave_node(
                    s2,
                    x,
                    y,
                    z,
                    rad2,
                    angel_offset + 1.570796f32,
                    angel / 3.0f32,
                    angle,
                    max_angle,
                    1.0f64,
                );
                return;
            }
            if !is_large_cave && local_random.next_int(4) == 0 {
                angle += 1;
                continue;
            }

            let distance_x = x - real_x;
            let distance_z = z - real_z;
            let angel_diff = (max_angle - angle) as f64;
            let new_radius = (radius + 2.0f32 + 16.0f32) as f64;
            if distance_x * distance_x + distance_z * distance_z - angel_diff * angel_diff
                > new_radius * new_radius
            {
                return;
            }

            if x < real_x - 16.0f64 - offset_xz * 2.0f64
                || z < real_z - 16.0f64 - offset_xz * 2.0f64
                || x > real_x + 16.0f64 + offset_xz * 2.0f64
                || z > real_z + 16.0f64 + offset_xz * 2.0f64
            {
                angle += 1;
                continue;
            }

            let center_x = x - (self.target_cx.wrapping_shl(4) as f64);
            let center_z = z - (self.target_cz.wrapping_shl(4) as f64);
            if self.carve(center_x, y, center_z, offset_xz, offset_y, offset_xz) && is_large_cave {
                break;
            }
            angle += 1;
        }
    }
}

ffi_export! { -1;
/// Fused whole-chunk `PopulatorCaves.populate` (`17x17` neighbor-chunk window, `0-ULP` parity with
/// `java.util.Random` + `MathHelper.SIN_TABLE`).
///
/// `cfg13_ptr`: `[bedrockLayer, checkAreaSize, worldHeightCap, caveRarity, caveFrequency,
/// caveMinAltitude, caveMaxAltitude, individualCaveRarity, caveSystemFrequency,
/// caveSystemPocketChance, caveSystemPocketMinSize, caveSystemPocketMaxSize, evenCaveDistribution]`.
///
/// Mutates `cells_ptr[0..y_len * 256]` in place (`(dy << 8) | (x << 4) | z`) and records unique
/// modified cell indices into `out_dirty_indices_ptr[0..dirty_count]`, returning `dirty_count >= 0`
/// (`-1` on invalid arguments, `-2` if `out_dirty_cap` was exceeded).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_worldgen_carve_caves(
    level_seed: i64,
    chunk_x: i32,
    chunk_z: i32,
    y_base: i32,
    y_len: i32,
    cfg13_ptr: *const i32,
    sin_table65536_ptr: *const f32,
    biome_info256_ptr: *const u32,
    xz_luts_ptr: *const u32,
    xz_luts_len: i32,
    biomes_ptr: *const u8,
    cells_ptr: *mut u32,
    out_dirty_indices_ptr: *mut i32,
    out_dirty_cap: i32,
) -> i32 {
    if cfg13_ptr.is_null()
        || sin_table65536_ptr.is_null()
        || biome_info256_ptr.is_null()
        || biomes_ptr.is_null()
        || cells_ptr.is_null()
        || (out_dirty_cap > 0 && out_dirty_indices_ptr.is_null())
        || y_len <= 0
        || y_len > 384
        || xz_luts_len < 0
        || (xz_luts_len > 0 && xz_luts_ptr.is_null())
        || out_dirty_cap < 0
    {
        return -1;
    }

    let cfg = unsafe { std::slice::from_raw_parts(cfg13_ptr, 13) };
    let bedrock_layer = cfg[0];
    let check_area_size = cfg[1];
    let world_height_cap = cfg[2];
    let cave_rarity = cfg[3];
    let cave_frequency = cfg[4];
    let cave_min_altitude = cfg[5];
    let cave_max_altitude = cfg[6];
    let individual_cave_rarity = cfg[7];
    let cave_system_frequency = cfg[8];
    let cave_system_pocket_chance = cfg[9];
    let cave_system_pocket_min_size = cfg[10];
    let cave_system_pocket_max_size = cfg[11];
    let even_cave_distribution = cfg[12] != 0;

    if !(0..=64).contains(&check_area_size) || cave_frequency <= 0
        || y_base.checked_add(y_len - 1).is_none()
        || bedrock_layer.checked_sub(1).is_none()
        || bedrock_layer.checked_add(10).is_none()
        || world_height_cap.checked_sub(8).is_none()
        || cave_system_frequency.checked_add(cave_system_pocket_min_size).is_none()
        || cave_system_frequency.checked_add(cave_system_pocket_max_size).is_none()
    {
        return -1;
    }
    let (Some(min_cx), Some(max_cx), Some(min_cz), Some(max_cz)) = (
        chunk_x.checked_sub(check_area_size),
        chunk_x.checked_add(check_area_size),
        chunk_z.checked_sub(check_area_size),
        chunk_z.checked_add(check_area_size),
    ) else {
        return -1;
    };
    let Some(min_y) = bedrock_layer.checked_add(cave_min_altitude) else {
        return -1;
    };
    let Some(pocket_threshold) = cave_system_pocket_chance.checked_sub(1) else {
        return -1;
    };
    let inclusive_len = |low: i32, high: i32| {
        high.checked_sub(low)?.checked_add(1).filter(|&n| n > 0)
    };
    let (Some(altitude_count), Some(pocket_count)) = (
        inclusive_len(min_y, cave_max_altitude),
        inclusive_len(cave_system_pocket_min_size, cave_system_pocket_max_size),
    ) else {
        return -1;
    };

    let total_cells = (y_len as usize) * 256;
    let sin_table = unsafe { &*(sin_table65536_ptr as *const [f32; 65536]) };
    let biome_info = unsafe { &*(biome_info256_ptr as *const [u32; 256]) };
    let xz_luts = if xz_luts_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(xz_luts_ptr, xz_luts_len as usize) }
    };
    let biomes = unsafe { std::slice::from_raw_parts(biomes_ptr, total_cells) };
    let cells = unsafe { std::slice::from_raw_parts_mut(cells_ptr, total_cells) };
    let out_dirty = if out_dirty_cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_dirty_indices_ptr, out_dirty_cap as usize) }
    };

    // 384 * 256 / 64 = 1536 u64 words (12 KiB on stack).
    let mut dirty_bits = [0u64; 1536];
    let words_needed = (total_cells + 63) >> 6;
    let mut ctx = CaveCarveCtx {
        target_cx: chunk_x,
        target_cz: chunk_z,
        bedrock_layer,
        check_area_size,
        world_height_cap,
        y_base,
        y_len,
        sin_table,
        biome_info256: biome_info,
        xz_luts,
        biomes,
        cells,
        dirty_bits: &mut dirty_bits[..words_needed],
        out_dirty,
        dirty_count: 0,
        overflowed: false,
    };

    let mut rng = JavaRandom::new(level_seed);
    let world_long1 = rng.next_long();
    let world_long2 = rng.next_long();

    for cx in min_cx..=max_cx {
        for cz in min_cz..=max_cz {
            let random_x = (cx as i64).wrapping_mul(world_long1);
            let random_z = (cz as i64).wrapping_mul(world_long2);
            rng.set_seed(random_x ^ random_z ^ level_seed);

            let t1 = rng.next_int(cave_frequency) + 1;
            let t2 = rng.next_int(t1) + 1;
            let mut count_i = rng.next_int(t2);
            if even_cave_distribution {
                count_i = cave_frequency;
            }
            if rng.next_int(100) >= cave_rarity {
                count_i = 0;
            }

            for _ in 0..count_i {
                let x = (cx.wrapping_shl(4) + rng.next_int(16)) as f64;
                let y = if even_cave_distribution {
                    (min_y + rng.next_int(altitude_count)) as f64
                } else {
                    let u1 = rng.next_int(altitude_count) + 1;
                    (min_y + rng.next_int(u1)) as f64
                };
                let z = (cz.wrapping_shl(4) + rng.next_int(16)) as f64;

                let mut sys_count = cave_system_frequency;
                let mut large_spawned = false;
                if rng.next_int(100) <= individual_cave_rarity {
                    let large_seed = rng.next_long();
                    let large_radius = 1.0f32 + rng.next_float() * 6.0f32;
                    ctx.generate_cave_node(large_seed, x, y, z, large_radius, 0.0f32, 0.0f32, -1, -1, 0.5f64);
                    large_spawned = true;
                }
                if large_spawned || rng.next_int(100) <= pocket_threshold {
                    sys_count += cave_system_pocket_min_size + rng.next_int(pocket_count);
                }
                while sys_count > 0 {
                    sys_count -= 1;
                    let f1 = rng.next_float() * 6.283186f32;
                    let f2 = (rng.next_float() - 0.5f32) * 2.0f32 / 8.0f32;
                    let r1 = rng.next_float();
                    let r2 = rng.next_float();
                    let f3 = r1 * 2.0f32 + r2;
                    let node_seed = rng.next_long();
                    ctx.generate_cave_node(node_seed, x, y, z, f3, f1, f2, 0, 0, 1.0f64);
                }
            }
        }
    }

    if ctx.overflowed {
        -2
    } else {
        ctx.dirty_count as i32
    }
}
}

// ---------- NukkitRandom + OreType.spawn Capsule Vein Deduplicator ----------

#[derive(Clone, Copy)]
struct NukkitRng {
    seed: i64,
}

impl NukkitRng {
    #[inline(always)]
    fn from_state(seed: i64) -> Self {
        Self { seed }
    }

    #[inline(always)]
    fn next_signed_int(&mut self) -> i32 {
        let t = (((self.seed.wrapping_mul(65535).wrapping_add(31337)) as i32) >> 8).wrapping_add(1337);
        self.seed ^= t as i64;
        t
    }

    #[inline(always)]
    fn next_int(&mut self) -> i32 {
        self.next_signed_int() & 0x7FFF_FFFF
    }

    #[inline(always)]
    fn next_float(&mut self) -> f32 {
        (self.next_int() as f32) / (0x7FFF_FFFFi32 as f32)
    }

    #[inline(always)]
    fn next_double(&mut self) -> f64 {
        (self.next_int() as f64) / (0x7FFF_FFFFi32 as f64)
    }

    #[inline(always)]
    fn next_bounded_int(&mut self, bound: i32) -> i32 {
        if bound == 0 {
            0
        } else {
            self.next_int() % bound
        }
    }
}

ffi_export! { -1;
/// Evaluates `OreType.spawn` (`0-ULP` parity with `NukkitRandom` + `MathHelper.SIN_TABLE`),
/// deduplicating overlapping sphere coordinates on stack so Java avoids ~85% redundant
/// `level.getBlockIdAt` calls on large (`clusterSize = 17..128`) veins, and writes back the
/// exact 64-bit `NukkitRandom.seed` into `*out_seed_ptr`.
///
/// Returns unique coordinate triple count (`>= 0`, `3 * count` `i32`s in `out_xyz_ptr`),
/// `-1` on invalid arguments, or `-2` if `out_coords_cap` (`max triples`) was exceeded.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_worldgen_ore_vein_coords(
    initial_seed: i64,
    cluster_size: i32,
    x: i32,
    y: i32,
    z: i32,
    level_min_y: i32,
    level_max_y: i32,
    sin_table65536_ptr: *const f32,
    out_xyz_ptr: *mut i32,
    out_coords_cap: i32,
    out_seed_ptr: *mut i64,
) -> i32 {
    if sin_table65536_ptr.is_null()
        || out_xyz_ptr.is_null()
        || out_seed_ptr.is_null()
        || cluster_size < 0
        || out_coords_cap < 0
    {
        return -1;
    }
    let sin_table = unsafe { &*(sin_table65536_ptr as *const [f32; 65536]) };
    let out_xyz = unsafe { std::slice::from_raw_parts_mut(out_xyz_ptr, (out_coords_cap as usize) * 3) };

    const FLOAT_PI: f32 = std::f64::consts::PI as f32;
    let mut rng = NukkitRng::from_state(initial_seed);
    let pi_scaled = rng.next_float() * FLOAT_PI;
    let cs_f = cluster_size as f32;
    let x8_f = x.wrapping_add(8) as f32;
    let z8_f = z.wrapping_add(8) as f32;
    let sin_p = math_helper_sin(sin_table, pi_scaled);
    let cos_p = math_helper_cos(sin_table, pi_scaled);
    let scale_max_x = (x8_f + sin_p * cs_f / 8.0f32) as f64;
    let scale_min_x = (x8_f - sin_p * cs_f / 8.0f32) as f64;
    let scale_max_z = (z8_f + cos_p * cs_f / 8.0f32) as f64;
    let scale_min_z = (z8_f - cos_p * cs_f / 8.0f32) as f64;
    let scale_max_y = (y.wrapping_add(rng.next_bounded_int(3)).wrapping_sub(2)) as f64;
    let scale_min_y = (y.wrapping_add(rng.next_bounded_int(3)).wrapping_sub(2)) as f64;

    if cluster_size == 0 {
        unsafe { *out_seed_ptr = rng.seed };
        return 0;
    }

    // Center bounding anchor for 64 x 32 x 64 local bitset deduplication (2048 u64 = 16 KiB on stack).
    let base_x = floor_i32(scale_min_x.min(scale_max_x)) - 12;
    let base_y = floor_i32(scale_min_y.min(scale_max_y)) - 12;
    let base_z = floor_i32(scale_min_z.min(scale_max_z)) - 12;
    let mut seen = [0u64; 2048]; // (dy * 64 + dx) -> u64 bitmask over dz in 0..64

    let mut count = 0usize;
    let cap = out_coords_cap as usize;
    let cs_d = cluster_size as f64;

    for i in 0..cluster_size {
        let size_incr = (i as f32) / cs_f;
        let size_incr_d = size_incr as f64;
        let scale_x = scale_max_x + (scale_min_x - scale_max_x) * size_incr_d;
        let scale_y = scale_max_y + (scale_min_y - scale_max_y) * size_incr_d;
        let scale_z = scale_max_z + (scale_min_z - scale_max_z) * size_incr_d;
        let rand_size_offset = rng.next_double() * cs_d / 16.0f64;
        let sin_i = (math_helper_sin(sin_table, FLOAT_PI * size_incr) + 1.0f32) as f64;
        let rand_vec1 = sin_i * rand_size_offset + 1.0f64;
        let rand_vec2 = sin_i * rand_size_offset + 1.0f64;
        let half_v1 = rand_vec1 / 2.0f64;
        let half_v2 = rand_vec2 / 2.0f64;

        let min_x = floor_i32(scale_x - half_v1);
        let min_y = floor_i32(scale_y - half_v2).max(level_min_y);
        let min_z = floor_i32(scale_z - half_v1);
        let max_x = floor_i32(scale_x + half_v1);
        let max_y = floor_i32(scale_y + half_v2).min(level_max_y);
        let max_z = floor_i32(scale_z + half_v1);

        if min_y > max_y || min_x > max_x || min_z > max_z {
            continue;
        }

        for x_seg in min_x..=max_x {
            let x_val = ((x_seg as f64) + 0.5f64 - scale_x) / half_v1;
            let xx = x_val * x_val;
            if xx < 1.0f64 {
                let dx = x_seg.wrapping_sub(base_x);
                for y_seg in min_y..=max_y {
                    let y_val = ((y_seg as f64) + 0.5f64 - scale_y) / half_v2;
                    let xxyy = xx + y_val * y_val;
                    if xxyy < 1.0f64 {
                        let dy = y_seg.wrapping_sub(base_y);
                        let in_xy = (dx as u32) < 64 && (dy as u32) < 32;
                        let row_idx = if in_xy {
                            ((dy as usize) << 6) | (dx as usize)
                        } else {
                            0
                        };
                        for z_seg in min_z..=max_z {
                            let z_val = ((z_seg as f64) + 0.5f64 - scale_z) / half_v1;
                            if xxyy + z_val * z_val < 1.0f64 {
                                let dz = z_seg.wrapping_sub(base_z);
                                if in_xy && (dz as u32) < 64 {
                                    let bit = 1u64 << (dz as u32);
                                    if (seen[row_idx] & bit) != 0 {
                                        continue;
                                    }
                                    seen[row_idx] |= bit;
                                }
                                if count >= cap {
                                    return -2;
                                }
                                let o = count * 3;
                                out_xyz[o] = x_seg;
                                out_xyz[o + 1] = y_seg;
                                out_xyz[o + 2] = z_seg;
                                count += 1;
                            }
                        }
                    }
                }
            }
        }
    }

    unsafe { *out_seed_ptr = rng.seed };
    count as i32
}
}

// ---------- Fused Whole-Chunk Nether.generateChunk (SimplexF 3D + ClimateNoise) ----------

const SIMPLEX_GRAD3: [[f32; 3]; 12] = [
    [1.0, 1.0, 0.0],
    [-1.0, 1.0, 0.0],
    [1.0, -1.0, 0.0],
    [-1.0, -1.0, 0.0],
    [1.0, 0.0, 1.0],
    [-1.0, 0.0, 1.0],
    [1.0, 0.0, -1.0],
    [-1.0, 0.0, -1.0],
    [0.0, 1.0, 1.0],
    [0.0, -1.0, 1.0],
    [0.0, 1.0, -1.0],
    [0.0, -1.0, -1.0],
];

#[inline(always)]
fn simplex_f_get_noise_3d(
    perm_mod12: &[u8; 512],
    perm_raw: &[u8; 512],
    offset_x: f32,
    offset_y: f32,
    offset_z: f32,
    mut x: f32,
    mut y: f32,
    mut z: f32,
) -> f32 {
    const F3: f32 = 0.33333334f32;
    const G3: f32 = 0.16666667f32;

    x += offset_x;
    y += offset_y;
    z += offset_z;

    let s = (x + y + z) * F3;
    // Exact Java `(int) (x + s)` truncation toward zero:
    let i = (x + s) as i32;
    let j = (y + s) as i32;
    let k = (z + s) as i32;
    let t = (i.wrapping_add(j).wrapping_add(k) as f32) * G3;
    let x0 = x - ((i as f32) - t);
    let y0 = y - ((j as f32) - t);
    let z0 = z - ((k as f32) - t);

    let (i1, j1, k1, i2, j2, k2): (usize, usize, usize, usize, usize, usize) = if x0 >= y0 {
        if y0 >= z0 {
            (1, 0, 0, 1, 1, 0)
        } else if x0 >= z0 {
            (1, 0, 0, 1, 0, 1)
        } else {
            (0, 0, 1, 1, 0, 1)
        }
    } else if y0 < z0 {
        (0, 0, 1, 0, 1, 1)
    } else if x0 < z0 {
        (0, 1, 0, 0, 1, 1)
    } else {
        (0, 1, 0, 1, 1, 0)
    };

    let x1 = x0 - (i1 as f32) + G3;
    let y1 = y0 - (j1 as f32) + G3;
    let z1 = z0 - (k1 as f32) + G3;
    let x2 = x0 - (i2 as f32) + 2.0f32 * G3;
    let y2 = y0 - (j2 as f32) + 2.0f32 * G3;
    let z2 = z0 - (k2 as f32) + 2.0f32 * G3;
    let x3 = x0 - 1.0f32 + 3.0f32 * G3;
    let y3 = y0 - 1.0f32 + 3.0f32 * G3;
    let z3 = z0 - 1.0f32 + 3.0f32 * G3;

    let ii = (i & 255) as usize;
    let jj = (j & 255) as usize;
    let kk = (k & 255) as usize;

    let mut n = 0.0f32;
    unsafe {
        let t0 = 0.6f32 - x0 * x0 - y0 * y0 - z0 * z0;
        if t0 > 0.0f32 {
            let p_k = *perm_raw.get_unchecked(kk) as usize;
            let p_jk = *perm_raw.get_unchecked(jj + p_k) as usize;
            let gi = *perm_mod12.get_unchecked(ii + p_jk) as usize;
            let g = SIMPLEX_GRAD3.get_unchecked(gi);
            n += (((t0 * t0) * t0) * t0) * ((g[0] * x0 + g[1] * y0) + g[2] * z0);
        }

        let t1 = 0.6f32 - x1 * x1 - y1 * y1 - z1 * z1;
        if t1 > 0.0f32 {
            let p_k = *perm_raw.get_unchecked(kk + k1) as usize;
            let p_jk = *perm_raw.get_unchecked(jj + j1 + p_k) as usize;
            let gi = *perm_mod12.get_unchecked(ii + i1 + p_jk) as usize;
            let g = SIMPLEX_GRAD3.get_unchecked(gi);
            n += (((t1 * t1) * t1) * t1) * ((g[0] * x1 + g[1] * y1) + g[2] * z1);
        }

        let t2 = 0.6f32 - x2 * x2 - y2 * y2 - z2 * z2;
        if t2 > 0.0f32 {
            let p_k = *perm_raw.get_unchecked(kk + k2) as usize;
            let p_jk = *perm_raw.get_unchecked(jj + j2 + p_k) as usize;
            let gi = *perm_mod12.get_unchecked(ii + i2 + p_jk) as usize;
            let g = SIMPLEX_GRAD3.get_unchecked(gi);
            n += (((t2 * t2) * t2) * t2) * ((g[0] * x2 + g[1] * y2) + g[2] * z2);
        }

        let t3 = 0.6f32 - x3 * x3 - y3 * y3 - z3 * z3;
        if t3 > 0.0f32 {
            let p_k = *perm_raw.get_unchecked(kk + 1) as usize;
            let p_jk = *perm_raw.get_unchecked(jj + 1 + p_k) as usize;
            let gi = *perm_mod12.get_unchecked(ii + 1 + p_jk) as usize;
            let g = SIMPLEX_GRAD3.get_unchecked(gi);
            n += (((t3 * t3) * t3) * t3) * ((g[0] * x3 + g[1] * y3) + g[2] * z3);
        }
    }

    32.0f32 * n
}

#[inline(always)]
fn simplex_f_noise_3d_norm(
    perm_mod12: &[u8; 512],
    perm_raw: &[u8; 512],
    params6: &[f32],
    x: f32,
    y: f32,
    z: f32,
) -> f32 {
    let ox = params6[0];
    let oy = params6[1];
    let oz = params6[2];
    let octaves = params6[3];
    let persistence = params6[4];
    let expansion = params6[5];

    let mut result = 0.0f32;
    let mut amp = 1.0f32;
    let mut freq = 1.0f32;
    let mut max = 0.0f32;
    let sx = x * expansion;
    let sy = y * expansion;
    let sz = z * expansion;

    let max_oct = (octaves.ceil() as i32).clamp(0, 64);
    for i in 0..max_oct {
        if (i as f32) < octaves {
            result += simplex_f_get_noise_3d(perm_mod12, perm_raw, ox, oy, oz, sx * freq, sy * freq, sz * freq) * amp;
            max += amp;
            freq *= 2.0f32;
            amp *= persistence;
        }
    }
    result / max
}

#[inline(always)]
fn select_nether_biome(temperature: f64, humidity: f64) -> (u8, i32, i32) {
    let wastes = temperature * temperature + humidity * humidity;
    let valley = temperature * temperature + (humidity + 0.5) * (humidity + 0.5);
    let crimson = (temperature - 0.4) * (temperature - 0.4) + humidity * humidity;
    let warped = temperature * temperature + (humidity - 0.5) * (humidity - 0.5) + 0.375 * 0.375;
    let basalt = (temperature + 0.5) * (temperature + 0.5) + humidity * humidity + 0.175 * 0.175;
    let m1 = if valley < crimson { valley } else { crimson };
    let m2 = if warped < basalt { warped } else { basalt };
    let nearest = if m1 < m2 { m1 } else { m2 };

    if wastes <= nearest {
        (BIOME_HELL, BLOCK_ID_NETHERRACK, BLOCK_ID_NETHERRACK)
    } else if valley == nearest {
        (BIOME_SOUL_SAND_VALLEY, BLOCK_ID_SOUL_SAND, BLOCK_ID_SOUL_SAND)
    } else if crimson == nearest {
        (BIOME_CRIMSON_FOREST, BLOCK_ID_NETHERRACK, BLOCK_ID_CRIMSON_NYLIUM)
    } else if warped == nearest {
        (BIOME_WARPED_FOREST, BLOCK_ID_NETHERRACK, BLOCK_ID_WARPED_NYLIUM)
    } else {
        (BIOME_BASALT_DELTAS, BLOCK_ID_BASALT, BLOCK_ID_BASALT)
    }
}

ffi_export! { -1;
/// Fused whole-chunk `Nether.generateChunk` (`0-ULP` parity with Java):
/// - Evaluates `temperature` & `humidity` `ClimateNoise` across all 256 columns -> `out_biomes256_ptr`.
/// - Evaluates 3x 4-octave 3D `SimplexF` (`gen1` `8x8x126`, `gen2` `4x4x126`, `gen0` `16x16x126`
///   with exact left-to-right `f32` summation) + `NukkitRandom.nextBoundedInt(6)` ceiling depths.
/// - Packs all 8 subchunk sections (`y = 0..127`) into `StateBlockStorage`-ready `V0..V4` words
///   and block-ID palettes (`out_sec_desc40_ptr`, `out_words4096_ptr`, `out_pal128_ptr`).
/// - Populates `blockLight = 15` nibbles above lava (`y <= lava_height`) into `out_light6144_ptr`
///   (`3 * 2048` bytes for sections `0..2`), returning `light_sec_mask` (`0..=7`, bit `s` set iff
///   section `s` has non-zero block light) and writing updated `NukkitRandom.seed` to `*out_rng_seed_ptr`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_worldgen_nether_chunk(
    chunk_x: i32,
    chunk_z: i32,
    lava_height: i32,
    initial_rng_seed: i64,
    temp_perms_ptr: *const u8,
    temp_params_ptr: *const f64,
    temp_octaves: i32,
    hum_perms_ptr: *const u8,
    hum_params_ptr: *const f64,
    hum_octaves: i32,
    simplex_perms1536_ptr: *const i32,
    simplex_params18_ptr: *const f32,
    out_biomes256_ptr: *mut u8,
    out_sec_desc40_ptr: *mut i32,
    out_words4096_ptr: *mut u32,
    out_pal128_ptr: *mut i32,
    out_light6144_ptr: *mut u8,
    out_rng_seed_ptr: *mut i64,
) -> i32 {
    if temp_perms_ptr.is_null()
        || temp_params_ptr.is_null()
        || hum_perms_ptr.is_null()
        || hum_params_ptr.is_null()
        || simplex_perms1536_ptr.is_null()
        || simplex_params18_ptr.is_null()
        || out_biomes256_ptr.is_null()
        || out_sec_desc40_ptr.is_null()
        || out_words4096_ptr.is_null()
        || out_pal128_ptr.is_null()
        || out_light6144_ptr.is_null()
        || out_rng_seed_ptr.is_null()
        || temp_octaves <= 0
        || temp_octaves > 16
        || hum_octaves <= 0
        || hum_octaves > 16
        || !(0..=46).contains(&lava_height)
    {
        return -1;
    }

    let t_oct = temp_octaves as usize;
    let h_oct = hum_octaves as usize;
    let t_perms = unsafe { std::slice::from_raw_parts(temp_perms_ptr, t_oct * 1024) };
    let t_params = unsafe { std::slice::from_raw_parts(temp_params_ptr, t_oct * 8) };
    let h_perms = unsafe { std::slice::from_raw_parts(hum_perms_ptr, h_oct * 1024) };
    let h_params = unsafe { std::slice::from_raw_parts(hum_params_ptr, h_oct * 8) };
    let s_perms = unsafe { std::slice::from_raw_parts(simplex_perms1536_ptr, 3 * 512) };
    if !validate_perms(s_perms) {
        return -1;
    }
    let s_params = unsafe { std::slice::from_raw_parts(simplex_params18_ptr, 18) };
    for s in 0..3 {
        let oct = s_params[s * 6 + 3];
        if !oct.is_finite() || !(0.0..=64.0).contains(&oct) {
            return -1;
        }
    }

    let mut perm_raw = [[0u8; 512]; 3];
    let mut perm_mod12 = [[0u8; 512]; 3];
    for g in 0..3usize {
        for idx in 0..512usize {
            let v = s_perms[g * 512 + idx] as u8;
            perm_raw[g][idx] = v;
            perm_mod12[g][idx] = v % 12;
        }
    }

    let base_x = chunk_x.wrapping_shl(4);
    let base_z = chunk_z.wrapping_shl(4);

    let mut n1 = [0.0f32; 8 * 8 * 126];
    let mut n2 = [0.0f32; 4 * 4 * 126];

    let base_x1 = base_x >> 1;
    let base_z1 = base_z >> 1;
    for x1 in 0..8usize {
        let sx1 = (base_x1 + (x1 as i32)) as f32;
        for z1 in 0..8usize {
            let sz1 = (base_z1 + (z1 as i32)) as f32;
            let off = ((x1 << 3) | z1) * 126;
            for y in 1..127usize {
                n1[off + (y - 1)] =
                    simplex_f_noise_3d_norm(&perm_mod12[1], &perm_raw[1], &s_params[6..12], sx1, y as f32, sz1);
            }
        }
    }

    let base_x2 = base_x >> 2;
    let base_z2 = base_z >> 2;
    for x2 in 0..4usize {
        let sx2 = (base_x2 + (x2 as i32)) as f32;
        for z2 in 0..4usize {
            let sz2 = (base_z2 + (z2 as i32)) as f32;
            let off = ((x2 << 2) | z2) * 126;
            for y in 1..127usize {
                n2[off + (y - 1)] =
                    simplex_f_noise_3d_norm(&perm_mod12[2], &perm_raw[2], &s_params[12..18], sx2, y as f32, sz2);
            }
        }
    }

    let out_biomes = unsafe { std::slice::from_raw_parts_mut(out_biomes256_ptr, 256) };
    let out_desc = unsafe { std::slice::from_raw_parts_mut(out_sec_desc40_ptr, 40) };
    let out_words = unsafe { std::slice::from_raw_parts_mut(out_words4096_ptr, 4096) };
    let out_pal = unsafe { std::slice::from_raw_parts_mut(out_pal128_ptr, 128) };
    let out_light = unsafe { std::slice::from_raw_parts_mut(out_light6144_ptr, 6144) };
    out_light.fill(0);

    // 8 sections x 4096 u16 block IDs (64 KiB on stack).
    let mut sec_blocks = [[0u16; 4096]; 8];
    let mut light_sec_mask = 0i32;
    let mut rng = NukkitRng::from_state(initial_rng_seed);

    for x in 0..16usize {
        let wx = base_x | (x as i32);
        let x1_off = (x >> 1) << 3;
        let x2_off = (x >> 2) << 2;
        let col_row = x << 4;
        let x_nibble_shift = ((x & 1) << 2) as u8;
        let x_byte_off = x >> 1;

        for z in 0..16usize {
            let wz = base_z | (z as i32);
            let col = col_row | z;
            let temp_v = sample_climate_noise(t_perms, t_params, t_oct, (wx as f64) * 0.25, (wz as f64) * 0.25);
            let hum_v = sample_climate_noise(h_perms, h_params, h_oct, (wx as f64) * 0.25, (wz as f64) * 0.25);
            let (biome_id, middle_block, cover_block) = select_nether_biome(temp_v, hum_v);
            out_biomes[col] = biome_id;

            let mut col_blocks = [0u16; 128];
            col_blocks[0] = BLOCK_ID_BEDROCK as u16;
            let mut ceil_i = 0i32;
            while ceil_i < rng.next_bounded_int(6) {
                col_blocks[(126 - ceil_i) as usize] = middle_block as u16;
                ceil_i += 1;
            }
            col_blocks[126] = middle_block as u16;
            col_blocks[127] = BLOCK_ID_BEDROCK as u16;

            let n1_base = (x1_off | (z >> 1)) * 126;
            let n2_base = (x2_off | (z >> 2)) * 126;
            let mut solid_lo = 0u64;
            let mut solid_hi = 0u64;
            let wx_f = wx as f32;
            let wz_f = wz as f32;

            for y in 1..127usize {
                let y_idx = y - 1;
                let mut val = 0.0f32;
                val += simplex_f_noise_3d_norm(
                    &perm_mod12[0],
                    &perm_raw[0],
                    &s_params[0..6],
                    wx_f,
                    y as f32,
                    wz_f,
                );
                val += n1[n1_base + y_idx];
                val += n2[n2_base + y_idx];

                if val > 0.0f32 {
                    col_blocks[y] = middle_block as u16;
                    if y < 64 {
                        solid_lo |= 1u64 << y;
                    } else {
                        solid_hi |= 1u64 << (y - 64);
                    }
                } else if (y as i32) <= lava_height {
                    col_blocks[y] = BLOCK_ID_LAVA as u16;
                    let ly_world = y + 1;
                    let l_sec = ly_world >> 4;
                    let ly = ly_world & 15;
                    let l_idx = l_sec * 2048 + ((ly << 7) | (z << 3) | x_byte_off);
                    out_light[l_idx] |= 0x0Fu8 << x_nibble_shift;
                    light_sec_mask |= 1 << l_sec;
                }
            }

            let mut lo = solid_lo;
            while lo != 0 {
                let y = lo.trailing_zeros() as usize;
                lo &= lo - 1;
                if col_blocks[y + 1] == 0 {
                    col_blocks[y] = cover_block as u16;
                }
            }
            let mut hi = solid_hi;
            while hi != 0 {
                let y = 64 + (hi.trailing_zeros() as usize);
                hi &= hi - 1;
                if col_blocks[y + 1] == 0 {
                    col_blocks[y] = cover_block as u16;
                }
            }

            let cell_col_base = col << 4;
            for sec in 0..8usize {
                sec_blocks[sec][cell_col_base..cell_col_base + 16]
                    .copy_from_slice(&col_blocks[sec * 16..(sec + 1) * 16]);
            }
        }
    }

    let mut words_pos = 0usize;
    let mut pal_pos = 0usize;
    let mut slots = [0u8; 4096];

    for sec in 0..8usize {
        // StateBlockStorage invariant: palette slot 0 is always AIR (0) so `isEmpty()` only treats all-zero words as empty.
        let mut local_pal = [0i32; 16];
        let mut pal_len = 1usize;
        let mut non_air_seen = false;
        for idx in 0..4096usize {
            let bid = sec_blocks[sec][idx] as i32;
            if bid != 0 {
                non_air_seen = true;
            }
            let mut found = None;
            for (p_idx, &pv) in local_pal[..pal_len].iter().enumerate() {
                if pv == bid {
                    found = Some(p_idx);
                    break;
                }
            }
            let slot = match found {
                Some(s) => s,
                None => {
                    if pal_len >= 16 {
                        return -1;
                    }
                    local_pal[pal_len] = bid;
                    pal_len += 1;
                    pal_len - 1
                }
            };
            slots[idx] = slot as u8;
        }
        if !non_air_seen {
            out_desc[sec * 5] = 0;
            out_desc[sec * 5 + 1] = words_pos as i32;
            out_desc[sec * 5 + 2] = 0;
            out_desc[sec * 5 + 3] = pal_pos as i32;
            out_desc[sec * 5 + 4] = 1;
            if pal_pos + 1 > out_pal.len() {
                return -2;
            }
            out_pal[pal_pos] = 0;
            pal_pos += 1;
            continue;
        }

        let (bits, epw, word_count) = select_storage_bits(pal_len);
        if words_pos + word_count > out_words.len() || pal_pos + pal_len > out_pal.len() {
            return -2;
        }
        if word_count > 0 {
            pack_cells_u8_to_words(
                &slots,
                bits,
                epw,
                word_count,
                &mut out_words[words_pos..words_pos + word_count],
            );
        }
        out_pal[pal_pos..pal_pos + pal_len].copy_from_slice(&local_pal[..pal_len]);

        out_desc[sec * 5] = bits;
        out_desc[sec * 5 + 1] = words_pos as i32;
        out_desc[sec * 5 + 2] = word_count as i32;
        out_desc[sec * 5 + 3] = pal_pos as i32;
        out_desc[sec * 5 + 4] = pal_len as i32;
        words_pos += word_count;
        pal_pos += pal_len;
    }

    unsafe { *out_rng_seed_ptr = rng.seed };
    light_sec_mask
}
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

    #[test]
    fn cave_bounds_and_null_dirty_buffer() {
        assert_eq!(floor_i32(f64::MIN), i32::MIN);
        assert_eq!(floor_f32_i32(f32::MIN), i32::MIN);
        let sin = vec![0.0f32; 65536];
        let info = [0u32; 256];
        let biomes = [0u8; 256];
        let mut cells = [0u32; 256];
        let mut carve = |x, z, cfg: &[i32; 13], cap| unsafe {
            nukkit_worldgen_carve_caves(
                0, x, z, 0, 1, cfg.as_ptr(), sin.as_ptr(), info.as_ptr(),
                std::ptr::null(), 0, biomes.as_ptr(), cells.as_mut_ptr(), std::ptr::null_mut(), cap,
            )
        };
        let mut cfg = [-64, 0, 128, 0, 40, 8, 67, 25, 1, 0, 0, 4, 0];
        assert_eq!(carve(i32::MIN, i32::MAX, &cfg, 0), 0);
        assert_eq!(carve(0, 0, &cfg, 1), -1);
        cfg[1] = 64;
        assert_eq!(carve(0, 0, &cfg, 0), 0);
        assert_eq!(carve(i32::MIN, 0, &cfg, 0), -1);
        assert_eq!(carve(0, i32::MAX, &cfg, 0), -1);
        for (index, value) in [
            (1, -1), (1, 65), (2, i32::MIN), (5, i32::MIN), (6, i32::MAX),
            (8, i32::MAX), (9, i32::MIN), (10, i32::MIN), (11, i32::MAX),
        ] {
            let mut invalid = cfg;
            invalid[index] = value;
            assert_eq!(carve(0, 0, &invalid, 0), -1, "cfg[{index}] = {value}");
        }
    }

    #[test]
    fn abi_v12_climate_biomes3d_caves_ores_and_nether_kernels_work() {
        // 1. OverworldClimate samples + 3D biomes
        let mut c_perms = vec![0u8; OVERWORLD_CLIMATE_TOTAL_OCTAVES * 1024];
        for o in 0..(OVERWORLD_CLIMATE_TOTAL_OCTAVES * 2) {
            for i in 0..256usize {
                let v = ((i * 29 + o * 17) & 255) as u8;
                c_perms[o * 512 + i] = v;
                c_perms[o * 512 + i + 256] = v;
            }
        }
        let mut c_params = vec![0.0f64; OVERWORLD_CLIMATE_TOTAL_OCTAVES * 8];
        for o in 0..OVERWORLD_CLIMATE_TOTAL_OCTAVES {
            c_params[o * 8] = 0.0078125;
            c_params[o * 8 + 1] = 0.25;
            c_params[o * 8 + 2] = 11.25;
            c_params[o * 8 + 3] = 43.5;
            c_params[o * 8 + 4] = 97.75;
            c_params[o * 8 + 5] = 19.125;
            c_params[o * 8 + 6] = 71.375;
            c_params[o * 8 + 7] = 131.625;
        }
        let mut mods = vec![0.0f32; 256 * 3];
        for i in 0..256 {
            mods[i * 3 + 1] = 0.2;
            mods[i * 3 + 2] = 0.2;
        }
        let mut samples162 = [0.0f32; 162];
        let rc_clim = unsafe {
            nukkit_worldgen_overworld_climate_samples(
                8,
                -12,
                64,
                c_perms.as_ptr(),
                c_params.as_ptr(),
                mods.as_ptr(),
                samples162.as_mut_ptr(),
            )
        };
        assert_eq!(rc_clim, 0);
        assert!(samples162.iter().all(|v| v.is_finite()));

        let max_cave_y = [60i32; 256];
        let mut surface = [0u8; 256];
        let mut desc = [0i32; 24 * 5];
        let mut words = vec![0u32; 24 * 1024];
        let mut pal = vec![0i32; 24 * 256];
        let rc_bio = unsafe {
            nukkit_worldgen_overworld_biomes_3d(
                32,
                -48,
                64,
                -64,
                4,
                24,
                c_perms.as_ptr(),
                c_params.as_ptr(),
                mods.as_ptr(),
                max_cave_y.as_ptr(),
                surface.as_mut_ptr(),
                desc.as_mut_ptr(),
                words.as_mut_ptr(),
                words.len() as i32,
                pal.as_mut_ptr(),
                pal.len() as i32,
            )
        };
        assert_eq!(rc_bio, 0);
        // Top sky sections above y=64 must all collapse to sparse `-1` (`COPY_LAST_MARKER`)!
        assert_eq!(desc[23 * 5], -1);

        // 2. MathHelper SIN_TABLE + OreType.spawn deduplicator + PopulatorCaves
        let mut sin_table = vec![0.0f32; 65536];
        for (i, slot) in sin_table.iter_mut().enumerate() {
            *slot = ((i as f64) * std::f64::consts::PI * 2.0 / 65536.0).sin() as f32;
        }
        let mut ore_xyz = vec![0i32; 4096 * 3];
        let mut out_seed = 0i64;
        let ore_cnt = unsafe {
            nukkit_worldgen_ore_vein_coords(
                0x1234_5678,
                33,
                160,
                40,
                -96,
                -64,
                319,
                sin_table.as_ptr(),
                ore_xyz.as_mut_ptr(),
                4096,
                &mut out_seed,
            )
        };
        assert!(ore_cnt > 0);
        assert_ne!(out_seed, 0x1234_5678);
        // Verify coordinates are strictly unique!
        let mut uniq = std::collections::HashSet::new();
        for i in 0..(ore_cnt as usize) {
            let t = (ore_xyz[i * 3], ore_xyz[i * 3 + 1], ore_xyz[i * 3 + 2]);
            assert!(uniq.insert(t), "duplicate ore coordinate {t:?}");
        }

        let cfg13 = [-64, 8, 128, 100, 40, 8, 67, 25, 1, 0, 0, 4, 0];
        let mut biome_info = [0u32; 256];
        biome_info[1] = CAVE_BIOME_FLAG_COVERED_STATIC | ((BLOCK_ID_GRASS as u32) << BLOCK_DATA_BITS);
        biome_info[BIOME_LUSH_CAVES as usize] = CAVE_BIOME_FLAG_CAVE_FLOOR | (575u32 << BLOCK_DATA_BITS);
        let y_len = 192i32;
        let biomes = vec![BIOME_LUSH_CAVES; (y_len as usize) * 256];
        let mut cells = vec![(BLOCK_ID_STONE as u32) << BLOCK_DATA_BITS; (y_len as usize) * 256];
        let mut dirty_idx = vec![0i32; (y_len as usize) * 256];
        let carve = |cells: &mut [u32], dirty_ptr, dirty_cap| unsafe {
            nukkit_worldgen_carve_caves(
                0,
                200,
                508,
                -64,
                y_len,
                cfg13.as_ptr(),
                sin_table.as_ptr(),
                biome_info.as_ptr(),
                std::ptr::null(),
                0,
                biomes.as_ptr(),
                cells.as_mut_ptr(),
                dirty_ptr,
                dirty_cap,
            )
        };
        assert_eq!(carve(&mut cells.clone(), std::ptr::null_mut(), 0), -2);
        let dirty_cnt = carve(&mut cells, dirty_idx.as_mut_ptr(), dirty_idx.len() as i32);
        assert!(dirty_cnt > 0);

        // 3. Nether full chunk generator
        let mut s_perms = vec![0i32; 3 * 512];
        for g in 0..3 {
            for i in 0..256 {
                let v = ((i * 37 + g * 53) & 255) as i32;
                s_perms[g * 512 + i] = v;
                s_perms[g * 512 + i + 256] = v;
            }
        }
        let s_params: [f32; 18] = [
            12.0, 34.0, 56.0, 4.0, 0.25, 1.0 / 64.0,
            78.0, 90.0, 12.0, 4.0, 0.25, 1.0 / 64.0,
            34.0, 56.0, 78.0, 4.0, 0.25, 1.0 / 64.0,
        ];
        let mut n_biomes = [0u8; 256];
        let mut n_desc = [0i32; 40];
        let mut n_words = vec![0u32; 4096];
        let mut n_pal = [0i32; 128];
        let mut n_light = vec![0u8; 6144];
        let mut n_seed = 0i64;
        let mut generate_nether = |params: &[f32; 18]| unsafe {
            nukkit_worldgen_nether_chunk(
                2,
                -3,
                32,
                0xCAFE_BABE,
                c_perms.as_ptr(),
                c_params.as_ptr(),
                2,
                c_perms[2048..].as_ptr(),
                c_params[16..].as_ptr(),
                2,
                s_perms.as_ptr(),
                params.as_ptr(),
                n_biomes.as_mut_ptr(),
                n_desc.as_mut_ptr(),
                n_words.as_mut_ptr(),
                n_pal.as_mut_ptr(),
                n_light.as_mut_ptr(),
                &mut n_seed,
            )
        };
        for s in 0..3 {
            for oct in [f32::INFINITY, f32::NAN, 1.0e9, -1.0, 64.5] {
                let mut invalid = s_params;
                invalid[s * 6 + 3] = oct;
                assert_eq!(generate_nether(&invalid), -1, "simplex {s}, octaves {oct}");
            }
        }
        let light_mask = generate_nether(&s_params);
        assert!((0..=7).contains(&light_mask));
        assert_ne!(n_seed, 0xCAFE_BABE);
    }
}
