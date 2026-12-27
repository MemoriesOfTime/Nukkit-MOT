//! Zero-allocation 3D Bit-Voxel Flood-Fill & 2D Chamfer Octagonal Morphology Engine (`voxel.rs`).
//!
//! Accelerates schematic/structure terrain adaptation (`buildProfile` 3D flood-fills for captured
//! natural terrain, wild foliage, open border water, and exterior underground air, plus 2D
//! architectural footprint extraction and two-pass Chamfer octagonal distance transform) using
//! stamp-based thread-local scratch buffers (zero per-call heap allocations).

use std::cell::RefCell;

pub const ERR_INVALID_ARG: i32 = -1;

pub const STATE_AIR_EXACT: u8 = 0;
pub const STATE_RAW_TERRAIN: u8 = 1;
pub const STATE_SURFACE_SOIL: u8 = 2;
pub const STATE_WILD_FOLIAGE: u8 = 3;
pub const STATE_WATER: u8 = 4;
pub const STATE_LAVA: u8 = 5;
pub const STATE_DOOR: u8 = 6;
pub const STATE_EXTERIOR_DECOR: u8 = 7;
pub const STATE_ARCH: u8 = 8;
/// Non-zero block ID whose logical category is air/void (e.g. structure_void) — `blocks[i] != 0`, `sk == 0`.
pub const STATE_NONZERO_AIR: u8 = 9;

pub const KIND_AIR: u8 = 0;
pub const KIND_EXTERIOR_SUB_AIR: u8 = 1;
pub const KIND_CAPTURED_TERRAIN: u8 = 2;
pub const KIND_OPEN_BORDER_WATER: u8 = 3;
pub const KIND_ARCH: u8 = 4;

const COLLAR_WIDTH_FALLBACK_DIST: i32 = 14; // COLLAR_WIDTH (4) + 10
const CHAMFER_INF: i32 = 1_000_000;
const MAX_RETAINED_CELLS: usize = 512 * 1024;
const MAX_VOXEL_CELLS: usize = 16 * 1024 * 1024;

struct VoxelScratch {
    visited_stamp: Vec<u32>,
    cur_stamp: u32,
    queue: Vec<u32>,
    strict_arch_min_dy: Vec<i32>,
    oct: Vec<i32>,
}

impl VoxelScratch {
    const fn new() -> Self {
        Self {
            visited_stamp: Vec::new(),
            cur_stamp: 0,
            queue: Vec::new(),
            strict_arch_min_dy: Vec::new(),
            oct: Vec::new(),
        }
    }

    fn next_stamp(&mut self, total: usize) -> u32 {
        if self.visited_stamp.len() < total {
            self.visited_stamp.resize(total, 0);
        }
        self.cur_stamp = self.cur_stamp.wrapping_add(1);
        if self.cur_stamp == 0 {
            self.visited_stamp.fill(0);
            self.cur_stamp = 1;
        }
        self.cur_stamp
    }

    fn trim_if_oversized(&mut self) {
        if self.visited_stamp.capacity() > MAX_RETAINED_CELLS {
            self.visited_stamp = Vec::new();
            self.cur_stamp = 0;
        }
        if self.queue.capacity() > MAX_RETAINED_CELLS {
            self.queue = Vec::new();
        }
        if self.strict_arch_min_dy.capacity() > MAX_RETAINED_CELLS {
            self.strict_arch_min_dy = Vec::new();
        }
        if self.oct.capacity() > MAX_RETAINED_CELLS {
            self.oct = Vec::new();
        }
    }
}

thread_local! {
    static VOXEL_SCRATCH: RefCell<VoxelScratch> = const { RefCell::new(VoxelScratch::new()) };
}

#[inline(always)]
fn logical_state_kind(cs: u8) -> u8 {
    if cs == STATE_NONZERO_AIR {
        STATE_AIR_EXACT
    } else {
        cs
    }
}

#[inline(always)]
fn can_flood_raw_terrain(
    y: i32,
    col: usize,
    idx: usize,
    max_terrain_slice: i32,
    strict_arch_min_dy: &[i32],
    cell_states: &[u8],
) -> bool {
    let min_arch = unsafe { *strict_arch_min_dy.get_unchecked(col) };
    if y >= min_arch {
        return false;
    }
    if min_arch != i32::MAX && y > max_terrain_slice {
        return false;
    }
    let sk = logical_state_kind(unsafe { *cell_states.get_unchecked(idx) });
    sk == STATE_RAW_TERRAIN || sk == STATE_SURFACE_SOIL
}

ffi_export! { -1;
/// Computes the complete 3D terrain adaptation profile and 2D Chamfer octagonal distance field
/// for an `sx * sy * sz` blueprint in a single zero-allocation native call.
///
/// Layout:
/// - `cell_states_ptr`: `u8[sx * sy * sz]` indexed by `y * (sx * sz) + dz * sx + dx`
///   (`0 = exact air`, `1..=8 = STATE_*`, `9 = non-zero air state`).
/// - `out_cell_kind_ptr`: `u8[sx * sy * sz]` (`KIND_*` `0..=4`)
/// - `out_has_arch_ptr`: `u8[sx * sz]` (`0` or `1`)
/// - `out_arch_min_dy_ptr`: `i32[sx * sz]` (`-1` or `0..sy-1`)
/// - `out_ground_support_dy_ptr`: `i32[sx * sz]` (`-1` or `0..sy-1`)
/// - `out_dist_blocks_ptr`: `i32[sx * sz]` (rounded octagonal distance in blocks)
/// - `out_has_open_border_water_ptr`: `u8[sx * sz]` (`0` or `1`)
///
/// Returns `0` on success, `ERR_INVALID_ARG` (`-1`) on invalid dimensions or null pointers.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_voxel_build_terrain_profile(
    sx: i32,
    sy: i32,
    sz: i32,
    ground_slice_y: i32,
    cell_states_ptr: *const u8,
    out_cell_kind_ptr: *mut u8,
    out_has_arch_ptr: *mut u8,
    out_arch_min_dy_ptr: *mut i32,
    out_ground_support_dy_ptr: *mut i32,
    out_dist_blocks_ptr: *mut i32,
    out_has_open_border_water_ptr: *mut u8,
) -> i32 {
    if sx <= 0 || sy <= 0 || sz <= 0 || ground_slice_y < 0 || ground_slice_y >= sy {
        return ERR_INVALID_ARG;
    }
    if cell_states_ptr.is_null()
        || out_cell_kind_ptr.is_null()
        || out_has_arch_ptr.is_null()
        || out_arch_min_dy_ptr.is_null()
        || out_ground_support_dy_ptr.is_null()
        || out_dist_blocks_ptr.is_null()
        || out_has_open_border_water_ptr.is_null()
    {
        return ERR_INVALID_ARG;
    }

    let sx_u = sx as usize;
    let sy_u = sy as usize;
    let sz_u = sz as usize;
    let Some(area) = sx_u.checked_mul(sz_u) else {
        return ERR_INVALID_ARG;
    };
    let Some(total) = area.checked_mul(sy_u) else {
        return ERR_INVALID_ARG;
    };
    if total == 0 || total > MAX_VOXEL_CELLS {
        return ERR_INVALID_ARG;
    }
    if (cell_states_ptr as usize) == (out_cell_kind_ptr as usize) {
        return ERR_INVALID_ARG;
    }

    let cell_states = unsafe { std::slice::from_raw_parts(cell_states_ptr, total) };
    let cell_kind = unsafe { std::slice::from_raw_parts_mut(out_cell_kind_ptr, total) };
    let has_arch = unsafe { std::slice::from_raw_parts_mut(out_has_arch_ptr, area) };
    let arch_min_dy = unsafe { std::slice::from_raw_parts_mut(out_arch_min_dy_ptr, area) };
    let ground_support_dy = unsafe { std::slice::from_raw_parts_mut(out_ground_support_dy_ptr, area) };
    let dist_blocks = unsafe { std::slice::from_raw_parts_mut(out_dist_blocks_ptr, area) };
    let has_open_water = unsafe { std::slice::from_raw_parts_mut(out_has_open_border_water_ptr, area) };

    VOXEL_SCRATCH.with(|cell| {
        let mut sc = cell.borrow_mut();
        if sc.strict_arch_min_dy.len() < area {
            sc.strict_arch_min_dy.resize(area, i32::MAX);
        }
        sc.strict_arch_min_dy[..area].fill(i32::MAX);

        // 1. Minimum strict architectural Y per 2D column + initial cellKind fill.
        for y in 0..sy_u {
            let y_i32 = y as i32;
            let y_base = y * area;
            for col in 0..area {
                let cs = unsafe { *cell_states.get_unchecked(y_base + col) };
                unsafe {
                    *cell_kind.get_unchecked_mut(y_base + col) =
                        if cs == STATE_AIR_EXACT { KIND_AIR } else { KIND_ARCH };
                }
                let sk = logical_state_kind(cs);
                if matches!(sk, STATE_ARCH | STATE_DOOR | STATE_EXTERIOR_DECOR | STATE_LAVA)
                    && y_i32 < sc.strict_arch_min_dy[col]
                {
                    sc.strict_arch_min_dy[col] = y_i32;
                }
            }
        }

        let max_terrain_slice = ground_slice_y;
        let border_top = max_terrain_slice.saturating_add(4);

        // 2. 3D flood-fill of captured natural raw terrain / surface soil + upward wild foliage pass.
        {
            let stamp = sc.next_stamp(total);
            sc.queue.clear();

            for y in 0..sy_u {
                let y_i32 = y as i32;
                let y_base = y * area;
                for dz in 0..sz_u {
                    let z_border = dz == 0 || dz + 1 == sz_u;
                    for dx in 0..sx_u {
                        let border = z_border || dx == 0 || dx + 1 == sx_u;
                        if y != 0 && !(border && y_i32 <= border_top) {
                            continue;
                        }
                        let col = dz * sx_u + dx;
                        let idx = y_base + col;
                        if can_flood_raw_terrain(
                            y_i32,
                            col,
                            idx,
                            max_terrain_slice,
                            &sc.strict_arch_min_dy[..area],
                            cell_states,
                        ) {
                            sc.visited_stamp[idx] = stamp;
                            sc.queue.push(idx as u32);
                        }
                    }
                }
            }

            let mut head = 0usize;
            while head < sc.queue.len() {
                let idx = sc.queue[head] as usize;
                head += 1;
                cell_kind[idx] = KIND_CAPTURED_TERRAIN;
                let y = idx / area;
                let rem = idx - y * area;
                let dz = rem / sx_u;
                let dx = rem - dz * sx_u;
                let y_i32 = y as i32;

                let mut try_push = |ny: usize, ny_i32: i32, ndz: usize, ndx: usize| {
                    let ncol = ndz * sx_u + ndx;
                    let nidx = ny * area + ncol;
                    if sc.visited_stamp[nidx] != stamp
                        && can_flood_raw_terrain(
                            ny_i32,
                            ncol,
                            nidx,
                            max_terrain_slice,
                            &sc.strict_arch_min_dy[..area],
                            cell_states,
                        )
                    {
                        sc.visited_stamp[nidx] = stamp;
                        sc.queue.push(nidx as u32);
                    }
                };

                if dx > 0 {
                    try_push(y, y_i32, dz, dx - 1);
                }
                if dx + 1 < sx_u {
                    try_push(y, y_i32, dz, dx + 1);
                }
                if dz > 0 {
                    try_push(y, y_i32, dz - 1, dx);
                }
                if dz + 1 < sz_u {
                    try_push(y, y_i32, dz + 1, dx);
                }
                if y > 0 {
                    try_push(y - 1, y_i32 - 1, dz, dx);
                }
                if y + 1 < sy_u {
                    try_push(y + 1, y_i32 + 1, dz, dx);
                }
            }

            for y in 1..sy_u {
                let y_base = y * area;
                let below_base = (y - 1) * area;
                for col in 0..area {
                    let idx = y_base + col;
                    if cell_kind[below_base + col] == KIND_CAPTURED_TERRAIN
                        && logical_state_kind(cell_states[idx]) == STATE_WILD_FOLIAGE
                    {
                        cell_kind[idx] = KIND_CAPTURED_TERRAIN;
                    }
                }
            }
        }

        // 3. 3D flood-fill of open border water.
        has_open_water.fill(0);
        {
            let stamp = sc.next_stamp(total);
            sc.queue.clear();
            let water_top = (sy - 1).min(max_terrain_slice) as usize;
            for y in 0..=water_top {
                let y_i32 = y as i32;
                let y_base = y * area;
                for dz in 0..sz_u {
                    let z_border = dz == 0 || dz + 1 == sz_u;
                    for dx in 0..sx_u {
                        if !z_border && dx != 0 && dx + 1 != sx_u {
                            continue;
                        }
                        let col = dz * sx_u + dx;
                        let idx = y_base + col;
                        if y_i32 < sc.strict_arch_min_dy[col]
                            && logical_state_kind(cell_states[idx]) == STATE_WATER
                        {
                            sc.visited_stamp[idx] = stamp;
                            sc.queue.push(idx as u32);
                        }
                    }
                }
            }

            let mut head = 0usize;
            while head < sc.queue.len() {
                let idx = sc.queue[head] as usize;
                head += 1;
                cell_kind[idx] = KIND_OPEN_BORDER_WATER;
                let y = idx / area;
                let col = idx - y * area;
                has_open_water[col] = 1;
                let dz = col / sx_u;
                let dx = col - dz * sx_u;
                let y_i32 = y as i32;

                let mut try_water = |ny: usize, ny_i32: i32, ndz: usize, ndx: usize| {
                    if ny_i32 > max_terrain_slice {
                        return;
                    }
                    let ncol = ndz * sx_u + ndx;
                    let nidx = ny * area + ncol;
                    if sc.visited_stamp[nidx] != stamp
                        && ny_i32 < sc.strict_arch_min_dy[ncol]
                        && logical_state_kind(cell_states[nidx]) == STATE_WATER
                    {
                        sc.visited_stamp[nidx] = stamp;
                        sc.queue.push(nidx as u32);
                    }
                };

                if dx > 0 {
                    try_water(y, y_i32, dz, dx - 1);
                }
                if dx + 1 < sx_u {
                    try_water(y, y_i32, dz, dx + 1);
                }
                if dz > 0 {
                    try_water(y, y_i32, dz - 1, dx);
                }
                if dz + 1 < sz_u {
                    try_water(y, y_i32, dz + 1, dx);
                }
                if y > 0 {
                    try_water(y - 1, y_i32 - 1, dz, dx);
                }
                if y < water_top {
                    try_water(y + 1, y_i32 + 1, dz, dx);
                }
            }
        }

        // 4. 3D flood-fill of exterior subterranean air (`dy <= groundSliceY`).
        if ground_slice_y > 0 {
            let stamp = sc.next_stamp(total);
            sc.queue.clear();
            let sub_top_i32 = (sy - 1).min(ground_slice_y);
            let sub_top = sub_top_i32 as usize;

            for y in 0..=sub_top {
                let y_i32 = y as i32;
                let y_base = y * area;
                for dz in 0..sz_u {
                    let z_border = dz == 0 || dz + 1 == sz_u;
                    for dx in 0..sx_u {
                        if y != 0 && !z_border && dx != 0 && dx + 1 != sx_u {
                            continue;
                        }
                        let col = dz * sx_u + dx;
                        let idx = y_base + col;
                        if cell_states[idx] == STATE_AIR_EXACT && y_i32 < sc.strict_arch_min_dy[col] {
                            sc.visited_stamp[idx] = stamp;
                            sc.queue.push(idx as u32);
                        }
                    }
                }
            }

            let mut head = 0usize;
            while head < sc.queue.len() {
                let idx = sc.queue[head] as usize;
                head += 1;
                cell_kind[idx] = KIND_EXTERIOR_SUB_AIR;
                let y = idx / area;
                let col = idx - y * area;
                let dz = col / sx_u;
                let dx = col - dz * sx_u;
                let y_i32 = y as i32;

                let mut try_air = |ny: usize, ny_i32: i32, ndz: usize, ndx: usize| {
                    if ny_i32 > sub_top_i32 {
                        return;
                    }
                    let ncol = ndz * sx_u + ndx;
                    let nidx = ny * area + ncol;
                    if sc.visited_stamp[nidx] != stamp
                        && cell_states[nidx] == STATE_AIR_EXACT
                        && ny_i32 < sc.strict_arch_min_dy[ncol]
                    {
                        sc.visited_stamp[nidx] = stamp;
                        sc.queue.push(nidx as u32);
                    }
                };

                if dx > 0 {
                    try_air(y, y_i32, dz, dx - 1);
                }
                if dx + 1 < sx_u {
                    try_air(y, y_i32, dz, dx + 1);
                }
                if dz > 0 {
                    try_air(y, y_i32, dz - 1, dx);
                }
                if dz + 1 < sz_u {
                    try_air(y, y_i32, dz + 1, dx);
                }
                if y > 0 {
                    try_air(y - 1, y_i32 - 1, dz, dx);
                }
                if y < sub_top {
                    try_air(y + 1, y_i32 + 1, dz, dx);
                }
            }
        }

        // 5. 2D architectural footprint + two-pass Chamfer octagonal distance transform.
        if sc.oct.len() < area {
            sc.oct.resize(area, CHAMFER_INF);
        }
        let max_support_floor_dy = max_terrain_slice.saturating_add(1);
        let mut any_seed = false;

        for col in 0..area {
            has_arch[col] = 0;
            arch_min_dy[col] = -1;
            ground_support_dy[col] = -1;
            sc.oct[col] = CHAMFER_INF;
            for y in 0..sy_u {
                if cell_kind[y * area + col] == KIND_ARCH {
                    let y_i32 = y as i32;
                    has_arch[col] = 1;
                    arch_min_dy[col] = y_i32;
                    if y_i32 <= max_support_floor_dy {
                        ground_support_dy[col] = y_i32;
                    }
                    sc.oct[col] = 0;
                    any_seed = true;
                    break;
                }
            }
        }

        if !any_seed {
            dist_blocks.fill(COLLAR_WIDTH_FALLBACK_DIST);
        } else {
            let oct = &mut sc.oct[..area];
            for z in 0..sz_u {
                let row = z * sx_u;
                for x in 0..sx_u {
                    let idx = row + x;
                    let mut d = oct[idx];
                    if x > 0 {
                        d = d.min(oct[idx - 1] + 2);
                    }
                    if z > 0 {
                        d = d.min(oct[idx - sx_u] + 2);
                        if x > 0 {
                            d = d.min(oct[idx - sx_u - 1] + 3);
                        }
                        if x + 1 < sx_u {
                            d = d.min(oct[idx - sx_u + 1] + 3);
                        }
                    }
                    oct[idx] = d;
                }
            }
            for z in (0..sz_u).rev() {
                let row = z * sx_u;
                for x in (0..sx_u).rev() {
                    let idx = row + x;
                    let mut d = oct[idx];
                    if x + 1 < sx_u {
                        d = d.min(oct[idx + 1] + 2);
                    }
                    if z + 1 < sz_u {
                        d = d.min(oct[idx + sx_u] + 2);
                        if x + 1 < sx_u {
                            d = d.min(oct[idx + sx_u + 1] + 3);
                        }
                        if x > 0 {
                            d = d.min(oct[idx + sx_u - 1] + 3);
                        }
                    }
                    oct[idx] = d;
                }
            }
            for i in 0..area {
                dist_blocks[i] = (oct[i] + 1) / 2;
            }
        }

        sc.trim_if_oversized();
        0
    })
}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn terrain_profile_rejects_ground_outside_volume_before_writing() {
        let mut kind = 99u8;
        let mut arch = 0u8;
        let mut arch_min = 0;
        let mut support = 0;
        let mut dist = 0;
        let mut water = 0u8;
        for ground in [-1, 1, i32::MAX] {
            let result = unsafe {
                nukkit_voxel_build_terrain_profile(
                    1, 1, 1, ground, &STATE_AIR_EXACT, &mut kind, &mut arch,
                    &mut arch_min, &mut support, &mut dist, &mut water,
                )
            };
            assert_eq!(result, ERR_INVALID_ARG);
            assert_eq!(kind, 99);
        }
    }

    #[test]
    fn terrain_profile_flood_fills_soil_foliage_open_water_sub_air_and_chamfer_dist() {
        // 5x4x5 blueprint, ground_slice_y = 1:
        // - y=0..=1: stone/soil base around border, sealed underground bunker room at center (2,0..1,2)
        // - open water at border (0,1,2) connected to (1,1,2), plus sealed pool at (2,2,2) above arch floor!
        // - house walls/floor at (1..=3, 1..=2, 1..=3) except open water entrance, roof planter soil at (2,3,2)
        let (sx, sy, sz) = (5i32, 4i32, 5i32);
        let area = (sx * sz) as usize;
        let total = area * (sy as usize);
        let mut cs = vec![STATE_AIR_EXACT; total];
        let idx_of = |x: usize, y: usize, z: usize| -> usize { y * area + z * (sx as usize) + x };

        // Fill y=0 with raw terrain except exterior sub-air corner (0,0,0) and sealed bunker cell (2,1,2)
        for z in 0..5 {
            for x in 0..5 {
                cs[idx_of(x, 0, z)] = STATE_RAW_TERRAIN;
            }
        }
        cs[idx_of(0, 0, 0)] = STATE_AIR_EXACT; // exterior sub-air seed at y=0
        cs[idx_of(0, 1, 0)] = STATE_AIR_EXACT; // connected exterior sub-air at y=1

        // Border lawn soil + wild foliage at (4,1,4) and (4,2,4)
        cs[idx_of(4, 1, 4)] = STATE_SURFACE_SOIL;
        cs[idx_of(4, 2, 4)] = STATE_WILD_FOLIAGE;

        // Open border water at (0,1,2) -> (1,1,2)
        cs[idx_of(0, 1, 2)] = STATE_WATER;
        cs[idx_of(1, 1, 2)] = STATE_WATER;

        // House arch box at center (2,1,2) floor + (2,2,2) sealed pool + (2,3,2) roof garden soil
        cs[idx_of(2, 1, 2)] = STATE_ARCH;
        cs[idx_of(2, 2, 2)] = STATE_WATER; // above strictArchMinDy -> must stay KIND_ARCH!
        cs[idx_of(2, 3, 2)] = STATE_SURFACE_SOIL; // roof garden -> must stay KIND_ARCH!

        let mut cell_kind = vec![0u8; total];
        let mut has_arch = vec![0u8; area];
        let mut arch_min = vec![0i32; area];
        let mut support = vec![0i32; area];
        let mut dist = vec![0i32; area];
        let mut open_water = vec![0u8; area];

        let rc = unsafe {
            nukkit_voxel_build_terrain_profile(
                sx,
                sy,
                sz,
                1,
                cs.as_ptr(),
                cell_kind.as_mut_ptr(),
                has_arch.as_mut_ptr(),
                arch_min.as_mut_ptr(),
                support.as_mut_ptr(),
                dist.as_mut_ptr(),
                open_water.as_mut_ptr(),
            )
        };
        assert_eq!(rc, 0);

        // Exterior sub-air
        assert_eq!(cell_kind[idx_of(0, 0, 0)], KIND_EXTERIOR_SUB_AIR);
        assert_eq!(cell_kind[idx_of(0, 1, 0)], KIND_EXTERIOR_SUB_AIR);
        // Captured terrain + wild foliage above it
        assert_eq!(cell_kind[idx_of(4, 1, 4)], KIND_CAPTURED_TERRAIN);
        assert_eq!(cell_kind[idx_of(4, 2, 4)], KIND_CAPTURED_TERRAIN);
        // Open border water
        assert_eq!(cell_kind[idx_of(0, 1, 2)], KIND_OPEN_BORDER_WATER);
        assert_eq!(cell_kind[idx_of(1, 1, 2)], KIND_OPEN_BORDER_WATER);
        assert_eq!(open_water[2 * 5 + 1], 1);
        // Roof garden & pool above arch stay KIND_ARCH!
        assert_eq!(cell_kind[idx_of(2, 1, 2)], KIND_ARCH);
        assert_eq!(cell_kind[idx_of(2, 2, 2)], KIND_ARCH);
        assert_eq!(cell_kind[idx_of(2, 3, 2)], KIND_ARCH);
        // Center column (2,2) has arch at y=1, dist=0; corner (0,0) is 2 diagonal steps away -> oct=6 -> dist=3!
        let center_col = 2 * 5 + 2;
        assert_eq!(has_arch[center_col], 1);
        assert_eq!(arch_min[center_col], 1);
        assert_eq!(support[center_col], 1);
        assert_eq!(dist[center_col], 0);
        assert_eq!(dist[0], 3);
    }
}
