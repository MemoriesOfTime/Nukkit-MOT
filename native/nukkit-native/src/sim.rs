//! Off-heap ChunkColumn WorldMirror, SIMD-friendly batch entity physics/AI kernel,
//! exact IEEE-754 AABB block collision clip, 3D DDA line-of-sight raycast, and off-heap A* pathfinder.
//!
//! Safety & Parity Philosophy:
//! Every block in a mirrored 16x16x16 section is classified into a compact `u8` `CellClass`.
//! Any non-trivial block (liquids, hazards, stairs, slabs, fences, doors, custom blocks,
//! layer-1 waterlogging, deferred block updates, or unloaded chunks) maps to
//! `CELL_SPECIAL_FALLBACK (255)` and immediately triggers `OUT_FALLBACK_JAVA`, so the Java
//! engine executes its exact original code path with zero behavioral drift.

use std::cell::RefCell;
use std::mem::MaybeUninit;
use std::sync::atomic::{AtomicU64, Ordering};

static NEXT_WORLD_ID: AtomicU64 = AtomicU64::new(1);

// ---------- Compact Block Cell Classification ----------
pub const CELL_AIR: u8 = 0;
pub const CELL_SOLID_STD: u8 = 1; // Full 1x1x1 cube, friction = 0.6, no hazard/special
pub const CELL_SOLID_ICE: u8 = 2; // Full 1x1x1 cube, friction = 0.98
pub const CELL_SOLID_BLUE_ICE: u8 = 3; // Full 1x1x1 cube, friction = 0.989
pub const CELL_PASSABLE_DRY: u8 = 4; // Passable, non-solid, dry, no hazard/active-collide/climbable
pub const CELL_SPECIAL_FALLBACK: u8 = 255;

#[inline(always)]
fn is_solid_full(c: u8) -> bool {
    c == CELL_SOLID_STD || c == CELL_SOLID_ICE || c == CELL_SOLID_BLUE_ICE
}

#[inline(always)]
fn is_passable_clean(c: u8) -> bool {
    c == CELL_AIR || c == CELL_PASSABLE_DRY
}

#[inline(always)]
fn friction_for_cell(c: u8) -> f64 {
    match c {
        CELL_SOLID_STD => 0.6,
        CELL_SOLID_ICE => 0.98,
        CELL_SOLID_BLUE_ICE => 0.989,
        _ => 0.6,
    }
}

// ---------- Open-Addressed Off-Heap ChunkColumn Hash Table ----------
#[inline(always)]
fn pack_chunk_key(cx: i32, cz: i32) -> u64 {
    ((cx as u32 as u64) << 32) | (cz as u32 as u64)
}

#[inline(always)]
fn hash_u64(mut k: u64) -> usize {
    k ^= k >> 33;
    k = k.wrapping_mul(0xff51_afd7_ed55_8ccd);
    k ^= k >> 33;
    k = k.wrapping_mul(0xc4ce_b9fe_1a85_ec53);
    k ^= k >> 33;
    k as usize
}

struct DenseSection {
    cells: [u8; 4096],
    /// Bit `ly` (0..15) is 1 iff cell `(lx, ly, lz)` is not `CELL_AIR`/`CELL_PASSABLE_DRY`.
    non_clean_mask: [u16; 256],
    /// Bit `ly` (0..15) is 1 iff cell `(lx, ly, lz)` is `CELL_SPECIAL_FALLBACK`.
    special_mask: [u16; 256],
}

enum SectionStorage {
    Singleton(u8),
    Dense(Box<DenseSection>),
}

#[inline(always)]
fn y_range_mask(ly0: i32, ly1: i32) -> u16 {
    let lo = ly0 as u32;
    let hi = ly1 as u32;
    (((2u32 << hi) - (1u32 << lo)) & 0xFFFF) as u16
}

struct ChunkColumn {
    min_sy: i32,
    sections: Vec<SectionStorage>,
    caches_ready: bool,
    /// For each `(lx << 4) | lz`: highest `y` of a solid full cube that has ONLY clean passable/air
    /// above it, or `i16::MIN` if exposed to sky or covered by any `CELL_SPECIAL_FALLBACK` block.
    /// Checking `y <= top_solid_y[col]` is 100% mathematically equivalent to scanning top-down!
    top_solid_y: [i16; 256],
    /// For each `(lx << 4) | lz`: `0` = highest non-air block is known clean non-water (or all air),
    /// `1` = highest non-air block is `CELL_SPECIAL_FALLBACK` (could be water -> bail to Java).
    surface_state: [u8; 256],
}

impl ChunkColumn {
    fn new(first_sy: i32, storage: SectionStorage) -> Self {
        Self {
            min_sy: first_sy,
            sections: vec![storage],
            caches_ready: false,
            top_solid_y: [i16::MIN; 256],
            surface_state: [1u8; 256],
        }
    }

    fn set_section(&mut self, sy: i32, storage: SectionStorage) {
        self.caches_ready = false;
        if self.sections.is_empty() {
            self.min_sy = sy;
            self.sections.push(storage);
            return;
        }
        let cur_end = self.min_sy + self.sections.len() as i32;
        if sy < self.min_sy {
            let prepend = (self.min_sy - sy) as usize;
            let old = std::mem::take(&mut self.sections);
            let mut next = Vec::with_capacity(prepend + old.len());
            next.push(storage);
            for _ in 1..prepend {
                next.push(SectionStorage::Singleton(CELL_SPECIAL_FALLBACK));
            }
            next.extend(old);
            self.min_sy = sy;
            self.sections = next;
        } else if sy >= cur_end {
            let gap = (sy - cur_end) as usize;
            self.sections.reserve(gap + 1);
            for _ in 0..gap {
                self.sections.push(SectionStorage::Singleton(CELL_SPECIAL_FALLBACK));
            }
            self.sections.push(storage);
        } else {
            self.sections[(sy - self.min_sy) as usize] = storage;
        }
    }

    fn get_or_init_dense(&mut self, sy: i32) -> &mut DenseSection {
        self.caches_ready = false;
        let in_range = !self.sections.is_empty()
            && sy >= self.min_sy
            && sy < self.min_sy + self.sections.len() as i32;
        if in_range {
            let idx = (sy - self.min_sy) as usize;
            if !matches!(self.sections[idx], SectionStorage::Dense(_)) {
                self.sections[idx] = SectionStorage::Dense(Box::new(DenseSection {
                    cells: [CELL_SPECIAL_FALLBACK; 4096],
                    non_clean_mask: [0u16; 256],
                    special_mask: [0u16; 256],
                }));
            }
        } else {
            self.set_section(
                sy,
                SectionStorage::Dense(Box::new(DenseSection {
                    cells: [CELL_SPECIAL_FALLBACK; 4096],
                    non_clean_mask: [0u16; 256],
                    special_mask: [0u16; 256],
                })),
            );
        }
        let idx = (sy - self.min_sy) as usize;
        match &mut self.sections[idx] {
            SectionStorage::Dense(boxed) => boxed.as_mut(),
            SectionStorage::Singleton(_) => unreachable!(),
        }
    }

    fn clear_section(&mut self, sy: i32) {
        self.caches_ready = false;
        let idx = sy.wrapping_sub(self.min_sy) as usize;
        if idx < self.sections.len() {
            self.sections[idx] = SectionStorage::Singleton(CELL_SPECIAL_FALLBACK);
        }
    }

    #[inline(always)]
    fn cell(&self, lx: usize, y: i32, lz: usize) -> u8 {
        let sy = y >> 4;
        let idx = sy.wrapping_sub(self.min_sy) as usize;
        if idx >= self.sections.len() {
            return CELL_SPECIAL_FALLBACK;
        }
        match unsafe { self.sections.get_unchecked(idx) } {
            SectionStorage::Singleton(c) => *c,
            SectionStorage::Dense(sec) => {
                let off = (lx << 8) | (lz << 4) | ((y & 15) as usize);
                unsafe { *sec.cells.get_unchecked(off) }
            }
        }
    }

    /// The caller has already checked ordered bounds in this chunk. For a footprint
    /// up to 2x2 the four corners cover every column, even when two coincide.
    /// Any doubt falls through to the ordinary scan, including exact face contacts.
    #[inline(always)]
    fn small_box_is_clean(&self, x0: i32, y0: i32, z0: i32, x1: i32, y1: i32, z1: i32) -> bool {
        if (y0 >> 4) != (y1 >> 4) || x1 - x0 > 1 || z1 - z0 > 1 {
            return false;
        }
        let idx = (y0 >> 4).wrapping_sub(self.min_sy) as usize;
        match self.sections.get(idx) {
            Some(SectionStorage::Singleton(c)) => is_passable_clean(*c),
            Some(SectionStorage::Dense(sec)) => {
                let x = ((x0 & 15) as usize) << 4;
                let xx = ((x1 & 15) as usize) << 4;
                let z = (z0 & 15) as usize;
                let zz = (z1 & 15) as usize;
                // non_clean_mask includes every special cell as well as solid cells.
                let dirty = sec.non_clean_mask[x | z] | sec.non_clean_mask[x | zz]
                    | sec.non_clean_mask[xx | z] | sec.non_clean_mask[xx | zz];
                dirty & y_range_mask(y0 & 15, y1 & 15) == 0
            }
            None => false,
        }
    }

    /// The caller has proved a positive, at most 2x2 swept footprint in this chunk.
    /// Require support under *every* column, including cells touched only at a face.
    #[inline(always)]
    fn has_full_floor(&self, x0: i32, y: i32, z0: i32, x1: i32, z1: i32) -> bool {
        let idx = (y >> 4).wrapping_sub(self.min_sy) as usize;
        match self.sections.get(idx) {
            Some(SectionStorage::Singleton(c)) => is_solid_full(*c),
            Some(SectionStorage::Dense(sec)) => {
                let x = ((x0 & 15) as usize) << 8;
                let xx = ((x1 & 15) as usize) << 8;
                let z = (((z0 & 15) as usize) << 4) | (y & 15) as usize;
                let zz = (((z1 & 15) as usize) << 4) | (y & 15) as usize;
                is_solid_full(sec.cells[x | z]) && is_solid_full(sec.cells[x | zz])
                    && is_solid_full(sec.cells[xx | z]) && is_solid_full(sec.cells[xx | zz])
            }
            None => false,
        }
    }

    /// Returns `(non_clean_bits, special_bits)` masked to `y_mask` for column `col_idx` in section `sy`.
    #[inline(always)]
    fn section_col_masks(&self, sy: i32, col_idx: usize, y_mask: u16) -> (u16, u16) {
        let idx = sy.wrapping_sub(self.min_sy) as usize;
        if idx >= self.sections.len() {
            return (y_mask, y_mask);
        }
        match unsafe { self.sections.get_unchecked(idx) } {
            SectionStorage::Singleton(c) => {
                let c = *c;
                if is_passable_clean(c) {
                    (0, 0)
                } else if c == CELL_SPECIAL_FALLBACK {
                    (y_mask, y_mask)
                } else {
                    (y_mask, 0)
                }
            }
            SectionStorage::Dense(sec) => unsafe {
                (
                    *sec.non_clean_mask.get_unchecked(col_idx) & y_mask,
                    *sec.special_mask.get_unchecked(col_idx) & y_mask,
                )
            },
        }
    }

    /// Recomputes `top_solid_y` and `surface_state` across all 256 columns once after chunk sync.
    fn recompute_caches(&mut self) {
        if self.sections.is_empty() {
            self.top_solid_y.fill(i16::MIN);
            self.surface_state.fill(1);
            self.caches_ready = true;
            return;
        }
        let n_sec = self.sections.len();
        let min_sy = self.min_sy;

        // Track remaining unresolved columns for sky shade and surface state.
        // Fast-skip top uniform air sections (e.g., sy=19..5 in overworld/flat worlds!).
        let mut top_active = n_sec;
        while top_active > 0 {
            if let SectionStorage::Singleton(CELL_AIR) = self.sections[top_active - 1] {
                top_active -= 1;
            } else {
                break;
            }
        }

        if top_active == 0 {
            // Entire chunk column is AIR
            self.top_solid_y.fill(i16::MIN);
            self.surface_state.fill(0);
            self.caches_ready = true;
            return;
        }

        for lx in 0..16usize {
            for lz in 0..16usize {
                let col_idx = (lx << 4) | lz;
                let col_base = (lx << 8) | (lz << 4);
                let mut shade_done = false;
                let mut surf_done = false;
                let mut top_solid = i16::MIN;
                let mut surf = 0u8;

                let mut s = top_active;
                while s > 0 && !(shade_done && surf_done) {
                    s -= 1;
                    let sy = min_sy + s as i32;
                    match unsafe { self.sections.get_unchecked(s) } {
                        SectionStorage::Singleton(c) => {
                            let c = *c;
                            if c == CELL_AIR {
                                continue;
                            }
                            let top_y = ((sy << 4) + 15) as i16;
                            if !surf_done {
                                surf = if c == CELL_SPECIAL_FALLBACK { 1 } else { 0 };
                                surf_done = true;
                            }
                            if !shade_done && !is_passable_clean(c) {
                                top_solid = if is_solid_full(c) { top_y } else { i16::MIN };
                                shade_done = true;
                            }
                        }
                        SectionStorage::Dense(sec) => {
                            if !surf_done {
                                let col_bytes: [u8; 16] = unsafe {
                                    *(sec.cells.as_ptr().add(col_base) as *const [u8; 16])
                                };
                                let v128 = u128::from_le_bytes(col_bytes);
                                if v128 != 0 {
                                    let top_ly = 15usize - ((v128.leading_zeros() as usize) >> 3);
                                    let c = unsafe { *sec.cells.get_unchecked(col_base | top_ly) };
                                    surf = if c == CELL_SPECIAL_FALLBACK { 1 } else { 0 };
                                    surf_done = true;
                                }
                            }
                            if !shade_done {
                                let nc = unsafe { *sec.non_clean_mask.get_unchecked(col_idx) };
                                if nc != 0 {
                                    let top_ly = 15usize - (nc.leading_zeros() as usize);
                                    let c = unsafe { *sec.cells.get_unchecked(col_base | top_ly) };
                                    top_solid = if is_solid_full(c) {
                                        ((sy << 4) + top_ly as i32) as i16
                                    } else {
                                        i16::MIN
                                    };
                                    shade_done = true;
                                }
                            }
                        }
                    }
                }
                self.top_solid_y[col_idx] = top_solid;
                self.surface_state[col_idx] = surf;
            }
        }
        self.caches_ready = true;
    }

    #[inline]
    fn is_shaded_from_sky(&self, lx: usize, y: i32, lz: usize, world_max_y: i32) -> bool {
        if self.caches_ready {
            // Fast path: 1 array load + 1 compare!
            let max_sy_col = self.min_sy + self.sections.len() as i32 - 1;
            if max_sy_col < (world_max_y >> 4) {
                // Missing top sections above mirrored range -> treat as unknown (Java fallback)
                return false;
            }
            let top = unsafe { *self.top_solid_y.get_unchecked((lx << 4) | lz) } as i32;
            return y <= top;
        }
        // Fallback if finalize_chunk wasn't called (e.g. direct unit test)
        let min_sy = y >> 4;
        let max_sy = world_max_y >> 4;
        let col_base = (lx << 8) | (lz << 4);
        let mut sy = max_sy;
        while sy >= min_sy {
            let idx = sy.wrapping_sub(self.min_sy) as usize;
            if idx >= self.sections.len() {
                return false;
            }
            match unsafe { self.sections.get_unchecked(idx) } {
                SectionStorage::Singleton(c) => {
                    if is_solid_full(*c) {
                        return true;
                    }
                    if !is_passable_clean(*c) {
                        return false;
                    }
                }
                SectionStorage::Dense(sec) => {
                    let arr = &sec.cells;
                    let top_ly = if sy == max_sy { (world_max_y & 15) as usize } else { 15 };
                    let bot_ly = if sy == min_sy { (y & 15) as usize } else { 0 };
                    let mut ly = top_ly;
                    loop {
                        let c = unsafe { *arr.get_unchecked(col_base | ly) };
                        if is_solid_full(c) {
                            return true;
                        }
                        if !is_passable_clean(c) {
                            return false;
                        }
                        if ly == bot_ly {
                            break;
                        }
                        ly -= 1;
                    }
                }
            }
            sy -= 1;
        }
        false
    }
}

struct ChunkSlot {
    key: u64,
    occupied: bool,
    tombstone: bool,
    col: Option<ChunkColumn>,
}

impl ChunkSlot {
    fn empty() -> Self {
        Self {
            key: 0,
            occupied: false,
            tombstone: false,
            col: None,
        }
    }
}

pub struct WorldMirror {
    world_id: u64,
    slots: Vec<ChunkSlot>,
    mask: usize,
    len: usize,
    tombstones: usize,
}

impl WorldMirror {
    fn new(initial_cap: usize) -> Self {
        let cap = initial_cap.next_power_of_two().max(64);
        let mut slots = Vec::with_capacity(cap);
        for _ in 0..cap {
            slots.push(ChunkSlot::empty());
        }
        Self {
            world_id: NEXT_WORLD_ID.fetch_add(1, Ordering::Relaxed),
            slots,
            mask: cap - 1,
            len: 0,
            tombstones: 0,
        }
    }

    fn clear(&mut self) {
        for s in &mut self.slots {
            s.occupied = false;
            s.tombstone = false;
            s.col = None;
        }
        self.len = 0;
        self.tombstones = 0;
    }

    fn rehash(&mut self, new_cap: usize) {
        let cap = new_cap.next_power_of_two().max(64);
        let mask = cap - 1;
        let mut new_slots = Vec::with_capacity(cap);
        for _ in 0..cap {
            new_slots.push(ChunkSlot::empty());
        }
        for old in self.slots.drain(..) {
            if old.occupied {
                let mut idx = hash_u64(old.key) & mask;
                while new_slots[idx].occupied {
                    idx = (idx + 1) & mask;
                }
                new_slots[idx] = old;
            }
        }
        self.slots = new_slots;
        self.mask = mask;
        self.tombstones = 0;
    }

    #[inline]
    fn ensure_capacity(&mut self) {
        if (self.len + self.tombstones + 1) * 10 >= self.slots.len() * 6 {
            let next_cap = if self.len * 10 >= self.slots.len() * 5 {
                self.slots.len() * 2
            } else {
                self.slots.len()
            };
            self.rehash(next_cap);
        }
    }

    fn upsert_section(&mut self, cx: i32, cz: i32, sy: i32, storage: SectionStorage) {
        self.ensure_capacity();
        let key = pack_chunk_key(cx, cz);
        let mut idx = hash_u64(key) & self.mask;
        let mut first_tomb: Option<usize> = None;
        loop {
            let slot = &mut self.slots[idx];
            if slot.occupied {
                if slot.key == key {
                    if let Some(col) = slot.col.as_mut() {
                        col.set_section(sy, storage);
                    }
                    return;
                }
            } else if slot.tombstone {
                if first_tomb.is_none() {
                    first_tomb = Some(idx);
                }
            } else {
                let dst = first_tomb.unwrap_or(idx);
                if first_tomb.is_some() {
                    self.tombstones -= 1;
                }
                let s = &mut self.slots[dst];
                s.key = key;
                s.occupied = true;
                s.tombstone = false;
                s.col = Some(ChunkColumn::new(sy, storage));
                self.len += 1;
                return;
            }
            idx = (idx + 1) & self.mask;
        }
    }

    fn get_or_init_dense(&mut self, cx: i32, cz: i32, sy: i32) -> &mut DenseSection {
        self.ensure_capacity();
        let key = pack_chunk_key(cx, cz);
        let mut idx = hash_u64(key) & self.mask;
        let mut first_tomb: Option<usize> = None;
        let found_idx = loop {
            let slot = &self.slots[idx];
            if slot.occupied {
                if slot.key == key {
                    break idx;
                }
            } else if slot.tombstone {
                if first_tomb.is_none() {
                    first_tomb = Some(idx);
                }
            } else {
                let dst = first_tomb.unwrap_or(idx);
                if first_tomb.is_some() {
                    self.tombstones -= 1;
                }
                let s = &mut self.slots[dst];
                s.key = key;
                s.occupied = true;
                s.tombstone = false;
                s.col = Some(ChunkColumn::new(
                    sy,
                    SectionStorage::Dense(Box::new(DenseSection {
                        cells: [CELL_SPECIAL_FALLBACK; 4096],
                        non_clean_mask: [0u16; 256],
                        special_mask: [0u16; 256],
                    })),
                ));
                self.len += 1;
                break dst;
            }
            idx = (idx + 1) & self.mask;
        };
        self.slots[found_idx].col.as_mut().unwrap().get_or_init_dense(sy)
    }

    fn finalize_chunk(&mut self, cx: i32, cz: i32) {
        let key = pack_chunk_key(cx, cz);
        let mut idx = hash_u64(key) & self.mask;
        loop {
            let slot = &mut self.slots[idx];
            if slot.occupied {
                if slot.key == key {
                    if let Some(col) = slot.col.as_mut() {
                        col.recompute_caches();
                    }
                    return;
                }
            } else if !slot.tombstone {
                return;
            }
            idx = (idx + 1) & self.mask;
        }
    }

    fn get_or_create_column(&mut self, cx: i32, cz: i32, initial_sy: i32) -> &mut ChunkColumn {
        if (self.len + self.tombstones + 1) * 10 >= self.slots.len() * 7 {
            self.rehash(self.slots.len() * 2);
        }
        let key = pack_chunk_key(cx, cz);
        let mut idx = hash_u64(key) & self.mask;
        let mut first_tomb: Option<usize> = None;
        let found_idx = loop {
            let slot = &self.slots[idx];
            if slot.occupied {
                if slot.key == key {
                    break idx;
                }
            } else if slot.tombstone {
                if first_tomb.is_none() {
                    first_tomb = Some(idx);
                }
            } else {
                let dst = first_tomb.unwrap_or(idx);
                if first_tomb.is_some() {
                    self.tombstones -= 1;
                }
                let s = &mut self.slots[dst];
                s.key = key;
                s.occupied = true;
                s.tombstone = false;
                s.col = Some(ChunkColumn::new(initial_sy, SectionStorage::Singleton(CELL_AIR)));
                self.len += 1;
                break dst;
            }
            idx = (idx + 1) & self.mask;
        };
        self.slots[found_idx].col.as_mut().unwrap()
    }

    fn remove_section(&mut self, cx: i32, cz: i32, sy: i32) {
        let key = pack_chunk_key(cx, cz);
        let mut idx = hash_u64(key) & self.mask;
        loop {
            let slot = &mut self.slots[idx];
            if slot.occupied {
                if slot.key == key {
                    if let Some(col) = slot.col.as_mut() {
                        col.clear_section(sy);
                    }
                    return;
                }
            } else if !slot.tombstone {
                return;
            }
            idx = (idx + 1) & self.mask;
        }
    }

    fn remove_chunk(&mut self, cx: i32, cz: i32) {
        let key = pack_chunk_key(cx, cz);
        let mut idx = hash_u64(key) & self.mask;
        loop {
            let slot = &mut self.slots[idx];
            if slot.occupied {
                if slot.key == key {
                    slot.occupied = false;
                    slot.tombstone = true;
                    slot.col = None;
                    self.len -= 1;
                    self.tombstones += 1;
                    return;
                }
            } else if !slot.tombstone {
                return;
            }
            idx = (idx + 1) & self.mask;
        }
    }

    #[inline(always)]
    fn get_column(&self, cx: i32, cz: i32) -> Option<&ChunkColumn> {
        let key = pack_chunk_key(cx, cz);
        let mut idx = hash_u64(key) & self.mask;
        loop {
            let slot = unsafe { self.slots.get_unchecked(idx) };
            if slot.occupied {
                if slot.key == key {
                    return slot.col.as_ref();
                }
            } else if !slot.tombstone {
                return None;
            }
            idx = (idx + 1) & self.mask;
        }
    }
}

/// 4-slot collision-free 2x2 chunk neighborhood cache (`slot = ((cx & 1) << 1) | (cz & 1)`).
/// Every entity's full vertical column AND any 2x2 chunk corner boundary hits with ZERO hash probes!
struct ChunkCache<'a> {
    world: &'a WorldMirror,
    cx: [i32; 4],
    cz: [i32; 4],
    col: [Option<&'a ChunkColumn>; 4],
}

impl<'a> ChunkCache<'a> {
    #[inline(always)]
    fn new(world: &'a WorldMirror) -> Self {
        Self {
            world,
            cx: [i32::MIN; 4],
            cz: [i32::MIN; 4],
            col: [None; 4],
        }
    }

    #[inline(always)]
    fn column(&mut self, cx: i32, cz: i32) -> Option<&'a ChunkColumn> {
        let slot = (((cx & 1) << 1) | (cz & 1)) as usize;
        unsafe {
            if *self.cx.get_unchecked(slot) != cx || *self.cz.get_unchecked(slot) != cz {
                *self.cx.get_unchecked_mut(slot) = cx;
                *self.cz.get_unchecked_mut(slot) = cz;
                *self.col.get_unchecked_mut(slot) = self.world.get_column(cx, cz);
            }
            *self.col.get_unchecked(slot)
        }
    }

    #[inline(always)]
    fn cell(&mut self, x: i32, y: i32, z: i32) -> u8 {
        match self.column(x >> 4, z >> 4) {
            Some(col) => col.cell((x & 15) as usize, y, (z & 15) as usize),
            None => CELL_SPECIAL_FALLBACK,
        }
    }
}

// ---------- FFI: WorldMirror Lifecycle & Sync ----------

ffi_export! { std::ptr::null_mut();
#[unsafe(no_mangle)]
pub extern "C" fn nukkit_sim_world_create() -> *mut WorldMirror {
    Box::into_raw(Box::new(WorldMirror::new(128)))
}
}

ffi_export! { ();
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_world_destroy(world: *mut WorldMirror) {
    if !world.is_null() {
        unsafe {
            drop(Box::from_raw(world));
        }
    }
}
}

ffi_export! { ();
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_world_clear(world: *mut WorldMirror) {
    if !world.is_null() {
        unsafe {
            (*world).clear();
        }
    }
}
}

ffi_export! { ();
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_world_remove_section(
    world: *mut WorldMirror,
    cx: i32,
    cz: i32,
    sy: i32,
) {
    if !world.is_null() && (-2048..=2048).contains(&sy) {
        unsafe {
            (*world).remove_section(cx, cz, sy);
        }
    }
}
}

ffi_export! { ();
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_world_remove_chunk(
    world: *mut WorldMirror,
    cx: i32,
    cz: i32,
    _min_sy: i32,
    _max_sy: i32,
) {
    if !world.is_null() {
        unsafe {
            (*world).remove_chunk(cx, cz);
        }
    }
}
}

ffi_export! { ();
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_world_finalize_chunk(
    world: *mut WorldMirror,
    cx: i32,
    cz: i32,
) {
    if !world.is_null() {
        unsafe {
            (*world).finalize_chunk(cx, cz);
        }
    }
}
}

ffi_export! { -1;
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_world_sync_singleton(
    world: *mut WorldMirror,
    cx: i32,
    cz: i32,
    sy: i32,
    _version: i32,
    cell_class: u8,
) -> i32 {
    if world.is_null() || !(-2048..=2048).contains(&sy) {
        return -1;
    }
    let w = unsafe { &mut *world };
    w.upsert_section(cx, cz, sy, SectionStorage::Singleton(cell_class));
    0
}
}

ffi_export! { -1;
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_world_sync_packed(
    world: *mut WorldMirror,
    cx: i32,
    cz: i32,
    sy: i32,
    _version: i32,
    words_ptr: *const u32,
    words_len: i32,
    bits: i32,
    is_pow2: i32,
    pal_classes_ptr: *const u8,
    pal_len: i32,
) -> i32 {
    if world.is_null()
        || !(-2048..=2048).contains(&sy)
        || words_ptr.is_null()
        || pal_classes_ptr.is_null()
        || words_len <= 0
        || pal_len <= 0
        || bits <= 0
        || bits > 16
    {
        return -1;
    }
    let bits_u = bits as u32;
    let epw = (32 / bits_u) as usize;
    if epw == 0 {
        return -1;
    }
    if is_pow2 != 0 && (32 % bits_u) != 0 {
        return -1;
    }
    let needed_words = 4096usize.div_ceil(epw);
    if (words_len as usize) < needed_words {
        return -1;
    }

    let w = unsafe { &mut *world };
    let words = unsafe { std::slice::from_raw_parts(words_ptr, needed_words) };
    let pal = unsafe { std::slice::from_raw_parts(pal_classes_ptr, pal_len as usize) };
    let mask = ((1u64 << bits_u) - 1) as u32;
    let plen = pal.len();

    // Fast path: if every palette entry maps to the exact same cell class (and no out-of-range
    // cell index can exist when `first_cls != CELL_SPECIAL_FALLBACK`), store as 0-byte Singleton!
    let first_cls = pal[0];
    let mut uniform = true;
    for &c in &pal[1..] {
        if c != first_cls {
            uniform = false;
            break;
        }
    }
    if uniform && (first_cls == CELL_SPECIAL_FALLBACK || (bits_u < 32 && plen >= (1usize << bits_u))) {
        w.upsert_section(cx, cz, sy, SectionStorage::Singleton(first_cls));
        return 0;
    }

    // Reuse existing 5120-byte DenseSection in-place when updating a non-uniform section,
    // accumulating column bitmasks in registers before writing once per 16-cell column.
    let dense = w.get_or_init_dense(cx, cz, sy);
    let mut cell_idx = 0usize;
    let mut col_nc = 0u16;
    let mut col_sp = 0u16;
    for &word_in in words {
        let mut word = word_in;
        let limit = 4096usize.min(cell_idx + epw);
        while cell_idx < limit {
            let local = (word & mask) as usize;
            word >>= bits_u;
            let cls = if local < plen {
                unsafe { *pal.get_unchecked(local) }
            } else {
                CELL_SPECIAL_FALLBACK
            };
            unsafe {
                *dense.cells.get_unchecked_mut(cell_idx) = cls;
            }
            let ly = cell_idx & 15;
            if !is_passable_clean(cls) {
                let bit = 1u16 << ly;
                col_nc |= bit;
                if cls == CELL_SPECIAL_FALLBACK {
                    col_sp |= bit;
                }
            }
            if ly == 15 {
                let col = cell_idx >> 4;
                unsafe {
                    *dense.non_clean_mask.get_unchecked_mut(col) = col_nc;
                    *dense.special_mask.get_unchecked_mut(col) = col_sp;
                }
                col_nc = 0;
                col_sp = 0;
            }
            cell_idx += 1;
        }
    }
    0
}
}

#[inline]
fn unpack_packed_into_column(
    col: &mut ChunkColumn,
    sy: i32,
    words: &[u32],
    bits_u: u32,
    epw: usize,
    pal: &[u8],
) {
    let plen = pal.len();
    let first_cls = pal[0];
    let mut uniform = true;
    for &c in &pal[1..] {
        if c != first_cls {
            uniform = false;
            break;
        }
    }
    if uniform && (first_cls == CELL_SPECIAL_FALLBACK || (bits_u < 32 && plen >= (1usize << bits_u))) {
        col.set_section(sy, SectionStorage::Singleton(first_cls));
        return;
    }

    let dense = col.get_or_init_dense(sy);
    match bits_u {
        1 if plen >= 2 => {
            let c0 = pal[0];
            let c1 = pal[1];
            let nc0 = !is_passable_clean(c0);
            let nc1 = !is_passable_clean(c1);
            let sp0 = c0 == CELL_SPECIAL_FALLBACK;
            let sp1 = c1 == CELL_SPECIAL_FALLBACK;
            for (wi, &w_in) in words[..128].iter().enumerate() {
                let base_cell = wi * 32;
                let base_col = wi * 2;
                for half in 0..2usize {
                    let bits16 = ((w_in >> (half * 16)) & 0xFFFF) as u16;
                    let mut col_nc = 0u16;
                    let mut col_sp = 0u16;
                    if nc0 {
                        col_nc |= !bits16;
                    }
                    if nc1 {
                        col_nc |= bits16;
                    }
                    if sp0 {
                        col_sp |= !bits16;
                    }
                    if sp1 {
                        col_sp |= bits16;
                    }
                    let cell_off = base_cell + half * 16;
                    let mut b = bits16;
                    for ly in 0..16usize {
                        unsafe {
                            *dense.cells.get_unchecked_mut(cell_off + ly) =
                                if (b & 1) == 0 { c0 } else { c1 };
                        }
                        b >>= 1;
                    }
                    unsafe {
                        *dense.non_clean_mask.get_unchecked_mut(base_col + half) = col_nc;
                        *dense.special_mask.get_unchecked_mut(base_col + half) = col_sp;
                    }
                }
            }
        }
        2 => {
            let mut lut = [CELL_SPECIAL_FALLBACK; 4];
            for (i, &c) in pal.iter().take(4).enumerate() {
                lut[i] = c;
            }
            for (wi, &w_in) in words[..256].iter().enumerate() {
                let cell_off = wi * 16;
                let mut v = w_in;
                let mut col_nc = 0u16;
                let mut col_sp = 0u16;
                for ly in 0..16usize {
                    let cls = lut[(v & 3) as usize];
                    v >>= 2;
                    unsafe {
                        *dense.cells.get_unchecked_mut(cell_off + ly) = cls;
                    }
                    if !is_passable_clean(cls) {
                        let bit = 1u16 << ly;
                        col_nc |= bit;
                        if cls == CELL_SPECIAL_FALLBACK {
                            col_sp |= bit;
                        }
                    }
                }
                unsafe {
                    *dense.non_clean_mask.get_unchecked_mut(wi) = col_nc;
                    *dense.special_mask.get_unchecked_mut(wi) = col_sp;
                }
            }
        }
        4 => {
            let mut lut = [CELL_SPECIAL_FALLBACK; 16];
            for (i, &c) in pal.iter().take(16).enumerate() {
                lut[i] = c;
            }
            for col_i in 0..256usize {
                let w0 = words[col_i * 2];
                let w1 = words[col_i * 2 + 1];
                let combined = (w0 as u64) | ((w1 as u64) << 32);
                let cell_off = col_i * 16;
                let mut v = combined;
                let mut col_nc = 0u16;
                let mut col_sp = 0u16;
                for ly in 0..16usize {
                    let cls = lut[(v & 0xF) as usize];
                    v >>= 4;
                    unsafe {
                        *dense.cells.get_unchecked_mut(cell_off + ly) = cls;
                    }
                    if !is_passable_clean(cls) {
                        let bit = 1u16 << ly;
                        col_nc |= bit;
                        if cls == CELL_SPECIAL_FALLBACK {
                            col_sp |= bit;
                        }
                    }
                }
                unsafe {
                    *dense.non_clean_mask.get_unchecked_mut(col_i) = col_nc;
                    *dense.special_mask.get_unchecked_mut(col_i) = col_sp;
                }
            }
        }
        _ => {
            let mask = ((1u64 << bits_u) - 1) as u32;
            let mut cell_idx = 0usize;
            let mut col_nc = 0u16;
            let mut col_sp = 0u16;
            for &word_in in words {
                let mut word = word_in;
                let limit = 4096usize.min(cell_idx + epw);
                while cell_idx < limit {
                    let local = (word & mask) as usize;
                    word >>= bits_u;
                    let cls = if local < plen {
                        unsafe { *pal.get_unchecked(local) }
                    } else {
                        CELL_SPECIAL_FALLBACK
                    };
                    unsafe {
                        *dense.cells.get_unchecked_mut(cell_idx) = cls;
                    }
                    let ly = cell_idx & 15;
                    if !is_passable_clean(cls) {
                        let bit = 1u16 << ly;
                        col_nc |= bit;
                        if cls == CELL_SPECIAL_FALLBACK {
                            col_sp |= bit;
                        }
                    }
                    if ly == 15 {
                        let c = cell_idx >> 4;
                        unsafe {
                            *dense.non_clean_mask.get_unchecked_mut(c) = col_nc;
                            *dense.special_mask.get_unchecked_mut(c) = col_sp;
                        }
                        col_nc = 0;
                        col_sp = 0;
                    }
                    cell_idx += 1;
                }
            }
        }
    }
}

ffi_export! { -1;
/// Synchronizes `sec_count` (`1..=32`) sections of a single chunk `(cx, cz)` into `WorldMirror`
/// in ONE FFM call and ONE hash-table probe, optionally rebuilding column sky-shade/surface caches!
///
/// `sec_desc7x_ptr` holds `7 * sec_count` `i32` entries (`7` per section `s`):
/// - `desc[7*s + 0]`: `sy` (`-2048..=2048`)
/// - `desc[7*s + 1]`: `mode` (`0` = Singleton, `1` = Pow2 packed, `2` = Padded packed)
/// - `desc[7*s + 2]`: `words_off` inside `all_words` (for `mode 1 | 2`)
/// - `desc[7*s + 3]`: `words_len` (for `mode 1 | 2`)
/// - `desc[7*s + 4]`: `cell_class` (`0..=255`) for `mode 0`, or `bits` (`1..=16`) for `mode 1 | 2`
/// - `desc[7*s + 5]`: `pal_off` inside `all_pal` (for `mode 1 | 2`)
/// - `desc[7*s + 6]`: `pal_len` (for `mode 1 | 2`)
///
/// Returns `0` on success or `-1` on invalid arguments (leaving `WorldMirror` untouched on `-1`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_world_sync_chunk_batch(
    world: *mut WorldMirror,
    cx: i32,
    cz: i32,
    sec_count: i32,
    sec_desc7x_ptr: *const i32,
    all_words_ptr: *const u32,
    all_words_len: i32,
    all_pal_ptr: *const u8,
    all_pal_len: i32,
    finalize: i32,
) -> i32 {
    if world.is_null()
        || sec_count < 0
        || sec_count > 32
        || all_words_len < 0
        || all_pal_len < 0
        || (sec_count > 0 && sec_desc7x_ptr.is_null())
        || (all_words_len > 0 && all_words_ptr.is_null())
        || (all_pal_len > 0 && all_pal_ptr.is_null())
    {
        return -1;
    }
    if sec_count == 0 {
        if finalize != 0 {
            unsafe { (*world).finalize_chunk(cx, cz) };
        }
        return 0;
    }

    let sc = sec_count as usize;
    let desc = unsafe { std::slice::from_raw_parts(sec_desc7x_ptr, sc * 7) };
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

    // Pass 1: Validate all section descriptors before mutating WorldMirror.
    for s in 0..sc {
        let base = s * 7;
        let sy = desc[base];
        let mode = desc[base + 1];
        if !(-2048..=2048).contains(&sy) {
            return -1;
        }
        match mode {
            0 => {}
            1 | 2 => {
                let w_off = desc[base + 2];
                let w_len = desc[base + 3];
                let bits = desc[base + 4];
                let p_off = desc[base + 5];
                let p_len = desc[base + 6];
                if w_off < 0 || w_len <= 0 || p_off < 0 || p_len <= 0 || bits <= 0 || bits > 16 {
                    return -1;
                }
                let bits_u = bits as u32;
                let epw = (32 / bits_u) as usize;
                if epw == 0 || (mode == 1 && (32 % bits_u) != 0) {
                    return -1;
                }
                let needed_words = 4096usize.div_ceil(epw);
                if (w_len as usize) < needed_words {
                    return -1;
                }
                if (w_off as usize).checked_add(needed_words).is_none_or(|e| e > all_words.len())
                    || (p_off as usize).checked_add(p_len as usize).is_none_or(|e| e > all_pal.len())
                {
                    return -1;
                }
            }
            _ => return -1,
        }
    }

    // Pass 2: Single hash lookup on WorldMirror for all sections + optional finalize!
    let w = unsafe { &mut *world };
    let col = w.get_or_create_column(cx, cz, desc[0]);
    for s in 0..sc {
        let base = s * 7;
        let sy = desc[base];
        let mode = desc[base + 1];
        if mode == 0 {
            let cls = (desc[base + 4] & 0xFF) as u8;
            col.set_section(sy, SectionStorage::Singleton(cls));
        } else {
            let w_off = desc[base + 2] as usize;
            let bits_u = desc[base + 4] as u32;
            let epw = (32 / bits_u) as usize;
            let needed_words = 4096usize.div_ceil(epw);
            let p_off = desc[base + 5] as usize;
            let p_len = desc[base + 6] as usize;
            unpack_packed_into_column(
                col,
                sy,
                &all_words[w_off..w_off + needed_words],
                bits_u,
                epw,
                &all_pal[p_off..p_off + p_len],
            );
        }
    }
    if finalize != 0 {
        col.recompute_caches();
    }
    0
}
}

// ---------- Exact IEEE-754 AABB Offset Helpers (matching SimpleAxisAlignedBB) ----------

#[inline(always)]
fn floor_d(v: f64) -> i32 {
    v.floor() as i32
}

const MAX_CLIP_BOX_VOLUME: i64 = 256;

// Bounds are ordered and Y-clamped by the caller. Even i64 can overflow for three full i32 spans.
#[inline(always)]
fn check_clip_box_volume(x0: i32, y0: i32, z0: i32, x1: i32, y1: i32, z1: i32) -> Option<()> {
    let dx = x1 as i64 - x0 as i64 + 1;
    let dy = y1 as i64 - y0 as i64 + 1;
    let dz = z1 as i64 - z0 as i64 + 1;
    let vol = dx.checked_mul(dy)?.checked_mul(dz)?;
    if vol <= 0 || vol > MAX_CLIP_BOX_VOLUME {
        return None;
    }
    Some(())
}

#[inline(always)]
fn batch_position_in_bounds(x: f64, y: f64, z: f64) -> bool {
    x.abs() <= 3.0e7 && z.abs() <= 3.0e7 && y.abs() <= 1.0e5
}

#[inline(always)]
fn valid_batch_aabb(bb: &[f64; 6]) -> bool {
    batch_position_in_bounds(bb[0], bb[1], bb[2])
        && batch_position_in_bounds(bb[3], bb[4], bb[5])
        && bb[3] > bb[0] && bb[3] - bb[0] <= 16.0
        && bb[4] > bb[1] && bb[4] - bb[1] <= 16.0
        && bb[5] > bb[2] && bb[5] - bb[2] <= 16.0
}

/// Exact match for `SimpleAxisAlignedBB.calculateXOffset` where `self` is full cube `[bx..bx+1, by..by+1, bz..bz+1]`.
#[inline(always)]
fn cube_calc_x_offset(
    bx: f64,
    by: f64,
    bz: f64,
    min_x: f64,
    min_y: f64,
    min_z: f64,
    max_x: f64,
    max_y: f64,
    max_z: f64,
    dx: f64,
) -> f64 {
    if max_y <= by || min_y >= by + 1.0 {
        return dx;
    }
    if max_z <= bz || min_z >= bz + 1.0 {
        return dx;
    }
    if dx > 0.0 && max_x <= bx {
        let d1 = bx - max_x;
        if d1 < dx {
            return d1;
        }
    } else if dx < 0.0 && min_x >= bx + 1.0 {
        let d2 = (bx + 1.0) - min_x;
        if d2 > dx {
            return d2;
        }
    }
    dx
}

#[inline(always)]
fn cube_calc_z_offset(
    bx: f64,
    by: f64,
    bz: f64,
    min_x: f64,
    min_y: f64,
    min_z: f64,
    max_x: f64,
    max_y: f64,
    max_z: f64,
    dz: f64,
) -> f64 {
    if max_x <= bx || min_x >= bx + 1.0 {
        return dz;
    }
    if max_y <= by || min_y >= by + 1.0 {
        return dz;
    }
    if dz > 0.0 && max_z <= bz {
        let d1 = bz - max_z;
        if d1 < dz {
            return d1;
        }
    } else if dz < 0.0 && min_z >= bz + 1.0 {
        let d2 = (bz + 1.0) - min_z;
        if d2 > dz {
            return d2;
        }
    }
    dz
}

#[inline(always)]
fn cube_calc_y_offset(
    bx: f64,
    by: f64,
    bz: f64,
    min_x: f64,
    min_y: f64,
    min_z: f64,
    max_x: f64,
    max_y: f64,
    max_z: f64,
    dy: f64,
) -> f64 {
    if max_x <= bx || min_x >= bx + 1.0 {
        return dy;
    }
    if max_z <= bz || min_z >= bz + 1.0 {
        return dy;
    }
    if dy > 0.0 && max_y <= by {
        let d1 = by - max_y;
        if d1 < dy {
            return d1;
        }
    } else if dy < 0.0 && min_y >= by + 1.0 {
        let d2 = (by + 1.0) - min_y;
        if d2 > dy {
            return d2;
        }
    }
    dy
}

/// Exact block-collision AABB clip inside `WorldMirror` using uninitialized stack buffer (0 memset!).
/// `y_first`: false = BaseEntity.move (X -> Z -> Y), true = Entity.move (Y -> X -> Z).
#[inline(always)]
fn clip_aabb_in_mirror(
    sc: &mut ChunkCache<'_>,
    bb: [f64; 6],
    mut dx: f64,
    mut dy: f64,
    mut dz: f64,
    y_first: bool,
    world_min_y: i32,
    world_max_y: i32,
) -> Option<(f64, f64, f64, [f64; 6])> {
    let [mut min_x, mut min_y, mut min_z, mut max_x, mut max_y, mut max_z] = bb;
    let q_min_x = min_x + if dx < 0.0 { dx } else { 0.0 };
    let q_min_y = min_y + if dy < 0.0 { dy } else { 0.0 };
    let q_min_z = min_z + if dz < 0.0 { dz } else { 0.0 };
    let q_max_x = max_x + if dx > 0.0 { dx } else { 0.0 };
    let q_max_y = max_y + if dy > 0.0 { dy } else { 0.0 };
    let q_max_z = max_z + if dz > 0.0 { dz } else { 0.0 };
    if !(q_min_x + q_min_y + q_min_z + q_max_x + q_max_y + q_max_z).is_finite() {
        return None;
    }
    let bx0 = floor_d(q_min_x);
    let by0 = floor_d(q_min_y).max(world_min_y);
    let bz0 = floor_d(q_min_z);
    let bx1 = floor_d(q_max_x);
    let by1 = floor_d(q_max_y).min(world_max_y);
    let bz1 = floor_d(q_max_z);
    if bx0 > bx1 || by0 > by1 || bz0 > bz1 {
        return Some((dx, dy, dz, [min_x + dx, min_y + dy, min_z + dz, max_x + dx, max_y + dy, max_z + dz]));
    }
    check_clip_box_volume(bx0, by0, bz0, bx1, by1, bz1)?;

    // Uninitialized stack buffer: zero dead memset when 0 or 1-4 boxes collide!
    let mut boxes: [MaybeUninit<[f64; 3]>; 64] = unsafe { MaybeUninit::uninit().assume_init() };
    let mut count = 0usize;
    let sy0 = by0 >> 4;
    let sy1 = by1 >> 4;
    let same_chunk = (bx0 >> 4) == (bx1 >> 4) && (bz0 >> 4) == (bz1 >> 4);
    let single_col = if same_chunk {
        match sc.column(bx0 >> 4, bz0 >> 4) {
            Some(col) => Some(col),
            None => return None,
        }
    } else {
        None
    };
    #[cfg(test)]
    let single_col = single_col.filter(|_| !tests::FORCE_CUBE_SCAN.get());
    if let Some(col) = single_col {
        if col.small_box_is_clean(bx0, by0, bz0, bx1, by1, bz1) {
            return Some((dx, dy, dz, [min_x + dx, min_y + dy, min_z + dz, max_x + dx, max_y + dy, max_z + dz]));
        }
        // A downward sweep from an exact, continuous floor can only clip Y.
        // At least one cube supports either horizontal position (axis order differs
        // by entity). Keep untouched signed zeros exactly as the nonempty scan does.
        if dy < 0.0 && min_y == by0 as f64 + 1.0 && min_y < max_y && by0 < by1
            && bx1 - bx0 <= 1 && bz1 - bz0 <= 1
            && min_x < max_x && min_z < max_z
            && (y_first || (min_x + dx < max_x + dx && min_z + dz < max_z + dz))
            && q_min_x >= bx0 as f64 && q_max_x < bx1 as f64 + 1.0
            && q_min_z >= bz0 as f64 && q_max_z < bz1 as f64 + 1.0
            && col.small_box_is_clean(bx0, by0 + 1, bz0, bx1, by1, bz1)
            && col.has_full_floor(bx0, by0, bz0, bx1, bz1)
        {
            #[cfg(test)]
            tests::GROUNDED_HIT.set(true);
            if dx != 0.0 {
                min_x += dx;
                max_x += dx;
            }
            if dz != 0.0 {
                min_z += dz;
                max_z += dz;
            }
            return Some((dx, 0.0, dz, [min_x, min_y + 0.0, min_z, max_x, max_y + 0.0, max_z]));
        }
    }
    for bz in bz0..=bz1 {
        let bzf = bz as f64;
        let z_hit = q_max_z > bzf && q_min_z < bzf + 1.0;
        let cz = bz >> 4;
        let lz = (bz & 15) as usize;
        for bx in bx0..=bx1 {
            let bxf = bx as f64;
            let xz_hit = z_hit && q_max_x > bxf && q_min_x < bxf + 1.0;
            let col = match single_col {
                Some(c) => c,
                None => match sc.column(bx >> 4, cz) {
                    Some(c) => c,
                    None => return None,
                },
            };
            let col_idx = (((bx & 15) as usize) << 4) | lz;
            for sy in sy0..=sy1 {
                let ly0 = if sy == sy0 { by0 & 15 } else { 0 };
                let ly1 = if sy == sy1 { by1 & 15 } else { 15 };
                let (dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                if special != 0 {
                    return None;
                }
                if dirty == 0 || !xz_hit {
                    continue;
                }
                let mut bits = dirty;
                let base_y = sy << 4;
                while bits != 0 {
                    let ly = bits.trailing_zeros() as i32;
                    bits &= bits - 1;
                    let byf = (base_y + ly) as f64;
                    if q_max_y > byf && q_min_y < byf + 1.0 {
                        if count >= 64 {
                            return None;
                        }
                        boxes[count].write([bxf, byf, bzf]);
                        count += 1;
                    }
                }
            }
        }
    }

    if count == 0 {
        return Some((dx, dy, dz, [min_x + dx, min_y + dy, min_z + dz, max_x + dx, max_y + dy, max_z + dz]));
    }

    let slice = unsafe { std::slice::from_raw_parts(boxes.as_ptr() as *const [f64; 3], count) };
    if y_first {
        if dy != 0.0 {
            for &[bx, by, bz] in slice {
                dy = cube_calc_y_offset(bx, by, bz, min_x, min_y, min_z, max_x, max_y, max_z, dy);
            }
            min_y += dy;
            max_y += dy;
        }
        if dx != 0.0 {
            for &[bx, by, bz] in slice {
                dx = cube_calc_x_offset(bx, by, bz, min_x, min_y, min_z, max_x, max_y, max_z, dx);
            }
            min_x += dx;
            max_x += dx;
        }
        if dz != 0.0 {
            for &[bx, by, bz] in slice {
                dz = cube_calc_z_offset(bx, by, bz, min_x, min_y, min_z, max_x, max_y, max_z, dz);
            }
            min_z += dz;
            max_z += dz;
        }
    } else {
        if dx != 0.0 {
            for &[bx, by, bz] in slice {
                dx = cube_calc_x_offset(bx, by, bz, min_x, min_y, min_z, max_x, max_y, max_z, dx);
            }
            min_x += dx;
            max_x += dx;
        }
        if dz != 0.0 {
            for &[bx, by, bz] in slice {
                dz = cube_calc_z_offset(bx, by, bz, min_x, min_y, min_z, max_x, max_y, max_z, dz);
            }
            min_z += dz;
            max_z += dz;
        }
        if dy != 0.0 {
            for &[bx, by, bz] in slice {
                dy = cube_calc_y_offset(bx, by, bz, min_x, min_y, min_z, max_x, max_y, max_z, dy);
            }
            min_y += dy;
            max_y += dy;
        }
    }
    Some((dx, dy, dz, [min_x, min_y, min_z, max_x, max_y, max_z]))
}

ffi_export! { -1;
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_clip_aabb(
    world: *const WorldMirror,
    bb_io: *mut f64,
    dx: f64,
    dy: f64,
    dz: f64,
    y_first: i32,
    world_min_y: i32,
    world_max_y: i32,
    out_deltas: *mut f64,
) -> i32 {
    if world.is_null() || bb_io.is_null() || out_deltas.is_null() {
        return -1;
    }
    let w = unsafe { &*world };
    let bb_slice = unsafe { std::slice::from_raw_parts_mut(bb_io, 6) };
    let bb = [
        bb_slice[0],
        bb_slice[1],
        bb_slice[2],
        bb_slice[3],
        bb_slice[4],
        bb_slice[5],
    ];
    let mut sc = ChunkCache::new(w);
    match clip_aabb_in_mirror(&mut sc, bb, dx, dy, dz, y_first != 0, world_min_y, world_max_y) {
        Some((cdx, cdy, cdz, new_bb)) => {
            bb_slice.copy_from_slice(&new_bb);
            let out = unsafe { std::slice::from_raw_parts_mut(out_deltas, 3) };
            out[0] = cdx;
            out[1] = cdy;
            out[2] = cdz;
            0
        }
        None => 1,
    }
}
}

// ---------- Exact 3D Voxel DDA Line-of-Sight Raycast (NativeMobAi.clearRay) ----------

#[inline(always)]
fn first_boundary(pos: f64, dir: f64, cell: i32, sign: i32) -> f64 {
    if sign == 0 {
        f64::INFINITY
    } else {
        ((if sign > 0 { cell + 1 } else { cell }) as f64 - pos) / dir
    }
}

#[inline]
fn clear_ray_in_mirror(
    sc: &mut ChunkCache<'_>,
    fx: f64,
    fy: f64,
    fz: f64,
    tx_end: f64,
    ty_end: f64,
    tz_end: f64,
) -> i32 {
    let dx = tx_end - fx;
    let dy = ty_end - fy;
    let dz = tz_end - fz;
    let length = dx.abs().max(dy.abs().max(dz.abs()));
    if !length.is_finite() || length > 64.0 {
        return 0;
    }
    let mut x = floor_d(fx);
    let mut y = floor_d(fy);
    let mut z = floor_d(fz);
    let end_x = floor_d(tx_end);
    let end_y = floor_d(ty_end);
    let end_z = floor_d(tz_end);
    let sx = if dx > 0.0 { 1 } else if dx < 0.0 { -1 } else { 0 };
    let sy = if dy > 0.0 { 1 } else if dy < 0.0 { -1 } else { 0 };
    let sz = if dz > 0.0 { 1 } else if dz < 0.0 { -1 } else { 0 };
    let mut tx = first_boundary(fx, dx, x, sx);
    let mut ty = first_boundary(fy, dy, y, sy);
    let mut tz = first_boundary(fz, dz, z, sz);
    let step_x = if dx == 0.0 { f64::INFINITY } else { (1.0 / dx).abs() };
    let step_y = if dy == 0.0 { f64::INFINITY } else { (1.0 / dy).abs() };
    let step_z = if dz == 0.0 { f64::INFINITY } else { (1.0 / dz).abs() };
    for _ in 0..256 {
        let c = sc.cell(x, y, z);
        if is_solid_full(c) {
            return 0;
        }
        if !is_passable_clean(c) {
            return -1;
        }
        if x == end_x && y == end_y && z == end_z {
            return 1;
        }
        if tx <= ty && tx <= tz {
            x += sx;
            tx += step_x;
        } else if ty <= tz {
            y += sy;
            ty += step_y;
        } else {
            z += sz;
            tz += step_z;
        }
    }
    0
}

ffi_export! { -1;
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_clear_ray(
    world: *const WorldMirror,
    fx: f64,
    fy: f64,
    fz: f64,
    tx: f64,
    ty: f64,
    tz: f64,
) -> i32 {
    if world.is_null() {
        return -1;
    }
    let mut sc = ChunkCache::new(unsafe { &*world });
    clear_ray_in_mirror(&mut sc, fx, fy, fz, tx, ty, tz)
}
}

// ---------- Batch Walker Tick Simulation Kernel ----------

// Per-entity input flags
pub const IN_ON_GROUND: u32 = 1 << 0;
pub const IN_HAS_TARGET: u32 = 1 << 1;
pub const IN_HAS_FOLLOW_TARGET: u32 = 1 << 2;
pub const IN_CAN_ROTATE: u32 = 1 << 3;
pub const IN_MOB_AI_ENABLED: u32 = 1 << 4;
pub const IN_NEEDS_TARGET_SEARCH: u32 = 1 << 5;
pub const IN_TARGETS_ONLY_PLAYERS: u32 = 1 << 6;
pub const IN_IS_HOSTILE_MOB: u32 = 1 << 7;
pub const IN_IS_DROWNED_GOLEM_SHORSE: u32 = 1 << 8;
pub const IN_HAS_VIEWERS: u32 = 1 << 9;
pub const IN_ACTIVATION_CHECK: u32 = 1 << 10;
pub const IN_SUN_SENSITIVE: u32 = 1 << 11;
pub const IN_LOOKUP_FOR_TARGET: u32 = 1 << 12;

// Player flags
pub const PF_TARGETABLE_HOSTILE: u32 = 1 << 0;

// Per-entity output flags
pub const OUT_FAST_COMMIT: u32 = 1 << 0;
pub const OUT_FALLBACK_JAVA: u32 = 1 << 1;
pub const OUT_IN_TICKING_RANGE: u32 = 1 << 2;
pub const OUT_ON_GROUND: u32 = 1 << 3;
pub const OUT_COLLIDED_H: u32 = 1 << 4;
pub const OUT_COLLIDED_V: u32 = 1 << 5;
pub const OUT_MOVED: u32 = 1 << 6;
pub const OUT_CHUNK_CHANGED: u32 = 1 << 7;
pub const OUT_YAW_CHANGED: u32 = 1 << 8;
pub const OUT_FALL_RESET: u32 = 1 << 9;
pub const OUT_TARGET_CHANGED: u32 = 1 << 10;
pub const OUT_POS_CHANGED: u32 = 1 << 11;
pub const OUT_MOT_CHANGED: u32 = 1 << 12;
pub const OUT_STAY_MOVE_CHANGED: u32 = 1 << 13;
pub const OUT_ANIMAL_LOOK: u32 = 1 << 14;
pub const OUT_FOLLOW_HEAD_LOOK: u32 = 1 << 15;

/// Exact OpenJDK `java.lang.Math.round(double)` bit-level implementation
/// (handles `-1.5 -> -1`, `-0.5 -> 0`, `0.49999999999999994 -> 0`, `NaN -> 0`).
#[inline(always)]
fn java_round_f64(a: f64) -> i64 {
    let bits = a.to_bits();
    let biased_exp = ((bits >> 52) & 0x7ff) as i32;
    let shift = (52 + 1023 - 1) - biased_exp;
    if (shift & !63) == 0 {
        let mut r = (bits & 0x000f_ffff_ffff_ffff) | 0x0010_0000_0000_0000;
        if (bits as i64) < 0 {
            r = r.wrapping_neg();
        }
        (((r as i64) >> shift) + 1) >> 1
    } else if a.is_nan() {
        0
    } else {
        a as i64
    }
}

pub const ARCH_SHIFT: u32 = 16;
pub const ARCH_MASK: u32 = 0xff;

#[derive(Clone, Copy)]
struct WalkerArchetype {
    speed: f64,
    /// Exact Java `(double) (1 - getDrag())` where subtraction is performed in `f32`!
    drag_factor: f64,
    gravity: f64,
    stop_sq: f64,
    eye_height: f64,
}

const fn java_stop_sq(width: f32) -> f64 {
    let s = (width / 2.0f32) as f64 + 0.3f64;
    s * s
}

const fn java_stop_sq_scaled(width: f32, mult: f64) -> f64 {
    let s = ((width / 2.0f32) as f64 + 0.3f64) * mult;
    s * s
}

const fn java_eye_height(height: f32) -> f64 {
    (height / 2.0f32 + 0.1f32) as f64
}

const fn java_jump_stop_sq(width: f32) -> f64 {
    let s = (width / 2.0f32) as f64 + 0.05f64;
    s * s
}

const DRAG_FACTOR_NORMAL: f64 = (1.0f32 - 0.02f32) as f64;
const DRAG_FACTOR_CHICKEN: f64 = (1.0f32 - 0.2f32) as f64;
const GRAV_NORMAL: f64 = 0.08f32 as f64;

pub const ARCH_CREEPER: usize = 14;
pub const ARCH_WITHER_SKELETON: usize = 15;
pub const ARCH_ZOMBIE_BABY: usize = 16;
pub const ARCH_PIGMAN_ANGRY: usize = 17;
pub const ARCH_SPIDER: usize = 18;
pub const ARCH_CAVE_SPIDER: usize = 19;
pub const ARCH_PIGMAN_BABY: usize = 20;
pub const ARCH_SILVERFISH: usize = 21;
pub const ARCH_ENDERMITE: usize = 22;
pub const ARCH_POLAR_BEAR_ADULT: usize = 23;
pub const ARCH_POLAR_BEAR_BABY: usize = 24;
pub const ARCH_DROWNED: usize = 25;
pub const ARCH_IRON_GOLEM: usize = 26;
pub const ARCH_FOX_ADULT: usize = 27;
pub const ARCH_FOX_BABY: usize = 28;
pub const ARCH_GOAT_ADULT: usize = 29;
pub const ARCH_GOAT_BABY: usize = 30;
pub const ARCH_PANDA_ADULT: usize = 31;
pub const ARCH_PANDA_BABY: usize = 32;
pub const ARCH_CAMEL_ADULT: usize = 33;
pub const ARCH_CAMEL_BABY: usize = 34;
pub const ARCH_SNIFFER_ADULT: usize = 35;
pub const ARCH_SNIFFER_BABY: usize = 36;
pub const ARCH_ARMADILLO_ADULT: usize = 37;
pub const ARCH_ARMADILLO_BABY: usize = 38;
pub const ARCH_WANDERING_TRADER: usize = 39;
pub const ARCH_UNDEAD_HORSE_BABY: usize = 40;
pub const ARCH_PIGLIN_BRUTE: usize = 41;
pub const ARCH_RAVAGER: usize = 42;
pub const ARCH_HOGLIN: usize = 43;
pub const ARCH_VINDICATOR: usize = 44;
pub const ARCH_COPPER_GOLEM_ADULT: usize = 45;
pub const ARCH_COPPER_GOLEM_BABY: usize = 46;
pub const ARCH_LLAMA_ADULT: usize = 47;
pub const ARCH_LLAMA_BABY: usize = 48;
pub const ARCH_CAT_ADULT: usize = 49;
pub const ARCH_CAT_BABY: usize = 50;
pub const ARCH_OCELOT_ADULT: usize = 51;
pub const ARCH_OCELOT_BABY: usize = 52;
pub const ARCH_STRIDER_ADULT: usize = 53;
pub const ARCH_STRIDER_BABY: usize = 54;
pub const ARCH_EVOKER: usize = 55;
pub const ARCH_PILLAGER: usize = 56;
pub const ARCH_WITCH: usize = 57;
pub const ARCH_WOLF_ADULT: usize = 58;
pub const ARCH_WOLF_BABY: usize = 59;

const ARCHETYPES: [WalkerArchetype; 60] = [
    // 0: ARCH_ZOMBIE (and Husk, ZombieVillager, ZombieVillagerV2, passive adult ZombiePigman)
    WalkerArchetype { speed: 1.1, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 1: ARCH_COW_ADULT (and Mooshroom adult)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.9f32), eye_height: java_eye_height(1.4f32) },
    // 2: ARCH_COW_BABY (and Mooshroom baby)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.45f32), eye_height: java_eye_height(0.7f32) },
    // 3: ARCH_PIG_ADULT
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.9f32), eye_height: java_eye_height(0.9f32) },
    // 4: ARCH_PIG_BABY
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.45f32), eye_height: java_eye_height(0.45f32) },
    // 5: ARCH_SHEEP_ADULT
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.9f32), eye_height: java_eye_height(1.3f32) },
    // 6: ARCH_SHEEP_BABY
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.45f32), eye_height: java_eye_height(0.65f32) },
    // 7: ARCH_CHICKEN_ADULT
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_CHICKEN, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.4f32), eye_height: java_eye_height(0.7f32) },
    // 8: ARCH_CHICKEN_BABY
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_CHICKEN, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.2f32), eye_height: java_eye_height(0.35f32) },
    // 9: ARCH_SKELETON (and Stray, Bogged; non-living target)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.99f32) },
    // 10: ARCH_SKELETON_LIVING (EntityLiving target, nearbyDistanceMultiplier == 10)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq_scaled(0.6f32, 10.0), eye_height: java_eye_height(1.99f32) },
    // 11: ARCH_VILLAGER_ADULT
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.9f32) },
    // 12: ARCH_VILLAGER_BABY
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.3f32), eye_height: java_eye_height(0.95f32) },
    // 13: ARCH_HORSE_ADULT (and Donkey, Mule, SkeletonHorse, ZombieHorse adult)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.3965f32), eye_height: java_eye_height(1.6f32) },
    // 14: ARCH_CREEPER
    WalkerArchetype { speed: 0.9, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.7f32) },
    // 15: ARCH_WITHER_SKELETON
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.7f32), eye_height: java_eye_height(2.4f32) },
    // 16: ARCH_ZOMBIE_BABY (EntityZombie / EntityHusk baby: scale=0.5 halves AABB, unscaled width/height)
    WalkerArchetype { speed: 1.6, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 17: ARCH_PIGMAN_ANGRY (adult angry EntityZombiePigman: speed 1.15, melee < 1.44)
    WalkerArchetype { speed: 1.15, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 18: ARCH_SPIDER (EntitySpider: 1.4 x 0.9, speed 1.13, custom wall-climbing checkJump)
    WalkerArchetype { speed: 1.13, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.4f32), eye_height: java_eye_height(0.9f32) },
    // 19: ARCH_CAVE_SPIDER (EntityCaveSpider: 0.7 x 0.5, speed 1.3, standard EntityWalking.checkJump)
    WalkerArchetype { speed: 1.3, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.7f32), eye_height: java_eye_height(0.5f32) },
    // 20: ARCH_PIGMAN_BABY (baby EntityZombiePigman: speed 1.6, melee < 1.44)
    WalkerArchetype { speed: 1.6, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 21: ARCH_SILVERFISH (EntitySilverfish: 0.4 x 0.3, speed 1.4, melee < 1.0)
    WalkerArchetype { speed: 1.4, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.4f32), eye_height: java_eye_height(0.3f32) },
    // 22: ARCH_ENDERMITE (EntityEndermite: 0.4 x 0.3, speed 1.1, melee < 1.0)
    WalkerArchetype { speed: 1.1, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.4f32), eye_height: java_eye_height(0.3f32) },
    // 23: ARCH_POLAR_BEAR_ADULT (EntityPolarBear adult: 1.3 x 1.4, speed 1.25, melee < 1.44)
    WalkerArchetype { speed: 1.25, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.3f32), eye_height: java_eye_height(1.4f32) },
    // 24: ARCH_POLAR_BEAR_BABY (EntityPolarBear baby: 0.65 x 0.7 + scale 0.5, speed 1.25, melee < 1.44)
    WalkerArchetype { speed: 1.25, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.65f32), eye_height: java_eye_height(0.7f32) },
    // 25: ARCH_DROWNED (EntityDrowned adult: 0.6 x 1.95, speed 1.0, melee <= 1.0 when unarmed/non-trident)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 26: ARCH_IRON_GOLEM (EntityIronGolem: 1.4 x 2.9, speed 0.7, calm isAngryTo == -1)
    WalkerArchetype { speed: 0.7, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.4f32), eye_height: java_eye_height(2.9f32) },
    // 27: ARCH_FOX_ADULT (EntityFox adult: 0.7 x 0.6, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.7f32), eye_height: java_eye_height(0.6f32) },
    // 28: ARCH_FOX_BABY (EntityFox baby: unbranched getWidth/getHeight 0.7 x 0.6, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.7f32), eye_height: java_eye_height(0.6f32) },
    // 29: ARCH_GOAT_ADULT (EntityGoat adult: 1.3 x 0.9, speed 1.1)
    WalkerArchetype { speed: 1.1, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.3f32), eye_height: java_eye_height(0.9f32) },
    // 30: ARCH_GOAT_BABY (EntityGoat baby: branched 0.65 x 0.45, scale=0.5, speed 1.1)
    WalkerArchetype { speed: 1.1, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.65f32), eye_height: java_eye_height(0.45f32) },
    // 31: ARCH_PANDA_ADULT (EntityPanda adult: 1.125 x 1.25, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.125f32), eye_height: java_eye_height(1.25f32) },
    // 32: ARCH_PANDA_BABY (EntityPanda baby: unbranched 1.125 x 1.25, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.125f32), eye_height: java_eye_height(1.25f32) },
    // 33: ARCH_CAMEL_ADULT (EntityCamel adult: 1.7 x 2.375, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.7f32), eye_height: java_eye_height(2.375f32) },
    // 34: ARCH_CAMEL_BABY (EntityCamel baby: branched 0.85 x 1.1875, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.85f32), eye_height: java_eye_height(1.1875f32) },
    // 35: ARCH_SNIFFER_ADULT (EntitySniffer adult: 1.9 x 1.75, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.9f32), eye_height: java_eye_height(1.75f32) },
    // 36: ARCH_SNIFFER_BABY (EntitySniffer baby: branched 0.855 x 0.7875, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.855f32), eye_height: java_eye_height(0.7875f32) },
    // 37: ARCH_ARMADILLO_ADULT (EntityArmadillo adult: 0.7 x 0.65, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.7f32), eye_height: java_eye_height(0.65f32) },
    // 38: ARCH_ARMADILLO_BABY (EntityArmadillo baby: branched 0.42 x 0.39, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.42f32), eye_height: java_eye_height(0.39f32) },
    // 39: ARCH_WANDERING_TRADER (EntityWanderingTrader: 0.6 x 1.95, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 40: ARCH_UNDEAD_HORSE_BABY (EntitySkeletonHorse / EntityZombieHorse baby: branched 0.6982 x 0.8, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6982f32), eye_height: java_eye_height(0.8f32) },
    // 41: ARCH_PIGLIN_BRUTE (EntityPiglinBrute: 0.6 x 1.95, speed 1.0, melee < 1.44)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 42: ARCH_RAVAGER (EntityRavager: 1.95 x 2.2, speed 1.1, melee <= 1.5)
    WalkerArchetype { speed: 1.1, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(1.95f32), eye_height: java_eye_height(2.2f32) },
    // 43: ARCH_HOGLIN (EntityHoglin / EntityZoglin: unbranched 0.9 x 0.9, speed 1.0, melee <= 1.5)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.9f32), eye_height: java_eye_height(0.9f32) },
    // 44: ARCH_VINDICATOR (EntityVindicator: 0.6 x 1.95, speed 1.2, melee <= 1.0)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 45: ARCH_COPPER_GOLEM_ADULT (EntityCopperGolem adult: 0.875 x 1.0, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.875f32), eye_height: java_eye_height(1.0f32) },
    // 46: ARCH_COPPER_GOLEM_BABY (EntityCopperGolem baby: unbranched 0.875 x 1.0, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.875f32), eye_height: java_eye_height(1.0f32) },
    // 47: ARCH_LLAMA_ADULT (EntityLlama / EntityTraderLlama adult: 0.9 x 1.87, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.9f32), eye_height: java_eye_height(1.87f32) },
    // 48: ARCH_LLAMA_BABY (EntityLlama / EntityTraderLlama baby: branched 0.45 x 0.935, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.45f32), eye_height: java_eye_height(0.935f32) },
    // 49: ARCH_CAT_ADULT (EntityCat adult: 0.6 x 0.7, speed 1.0, noFallDamage)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(0.7f32) },
    // 50: ARCH_CAT_BABY (EntityCat baby: branched 0.3 x 0.35, scale=0.5, speed 1.2, noFallDamage)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.3f32), eye_height: java_eye_height(0.35f32) },
    // 51: ARCH_OCELOT_ADULT (EntityOcelot adult: 0.6 x 0.7, speed 1.4, noFallDamage)
    WalkerArchetype { speed: 1.4, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(0.7f32) },
    // 52: ARCH_OCELOT_BABY (EntityOcelot baby: branched 0.3 x 0.35, scale=0.5, speed 1.4, noFallDamage)
    WalkerArchetype { speed: 1.4, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.3f32), eye_height: java_eye_height(0.35f32) },
    // 53: ARCH_STRIDER_ADULT (EntityStrider adult: 0.9 x 1.7, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.9f32), eye_height: java_eye_height(1.7f32) },
    // 54: ARCH_STRIDER_BABY (EntityStrider baby: unbranched 0.9 x 1.7, scale=0.5, speed 1.2)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.9f32), eye_height: java_eye_height(1.7f32) },
    // 55: ARCH_EVOKER (EntityEvoker: 0.6 x 1.95, speed 1.1)
    WalkerArchetype { speed: 1.1, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 56: ARCH_PILLAGER (EntityPillager / EntityPiglin: 0.6 x 1.95, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 57: ARCH_WITCH (EntityWitch: 0.6 x 1.95, speed 1.0)
    WalkerArchetype { speed: 1.0, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(1.95f32) },
    // 58: ARCH_WOLF_ADULT (EntityWolf adult: 0.6 x 0.8, speed 1.2, melee < 1.5)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(0.8f32) },
    // 59: ARCH_WOLF_BABY (EntityWolf baby: unbranched 0.6 x 0.8, scale=0.5, speed 1.2, melee < 1.5)
    WalkerArchetype { speed: 1.2, drag_factor: DRAG_FACTOR_NORMAL, gravity: GRAV_NORMAL, stop_sq: java_stop_sq(0.6f32), eye_height: java_eye_height(0.8f32) },
];

const FASTMATH_SAFE_MIN: f64 = f64::from_bits(0x0010_0000_0000_0000); // 2.2250738585072014E-308
const FASTMATH_EIGHTHS: [u64; 14] = [
    0x0000000000000000, 0x3fc0000000000000, 0x3fd0000000000000, 0x3fd8000000000000,
    0x3fe0000000000000, 0x3fe4000000000000, 0x3fe8000000000000, 0x3fec000000000000,
    0x3ff0000000000000, 0x3ff2000000000000, 0x3ff4000000000000, 0x3ff6000000000000,
    0x3ff8000000000000, 0x3ffa000000000000,
];
const FASTMATH_TAN_A: [u64; 14] = [
    0x0000000000000000, 0x3fc01577c0000000, 0x3fd05785c0000000, 0x3fd9312d80000000,
    0x3fe17b4f40000000, 0x3fe7166680000000, 0x3fedcfa380000000, 0x3ff328a380000000,
    0x3ff8eb2440000000, 0x4000bd9600000000, 0x4008139940000000, 0x40142aebc0000000,
    0x402c33ed40000000, 0xc0326e4d00000000,
];
const FASTMATH_TAN_B: [u64; 14] = [
    0x0000000000000000, 0xbe40eaee5b1fba5f, 0xbe5bc3b3aa19c6c0, 0x3e366fe2bf10b114,
    0x3e6bf3474a431796, 0x3e53a83ddf05d806, 0xbe6eef11141f3c06, 0x3e75115a5dbf6d33,
    0x3e7cbee3a5b8acc8, 0x3e532451b242ac7c, 0x3e5f118d40a85840, 0x3e953f29e3a7b3e9,
    0x3ea0b887775a6a07, 0xbe9685c459b57c10,
];

/// Bit-exact port of OpenJDK `java.lang.FdLibm$Asin.compute(double)` (`Math.asin`).
#[inline(always)]
fn fdlibm_asin(x: f64) -> f64 {
    const PIO2_HI: f64 = 1.5707963267948966;
    const PIO2_LO: f64 = 6.123233995736766e-17;
    const PIO4_HI: f64 = 0.7853981633974483;
    const PS0: f64 = 0.16666666666666666;
    const PS1: f64 = -0.3255658186224009;
    const PS2: f64 = 0.20121253213486293;
    const PS3: f64 = -0.04005553450067941;
    const PS4: f64 = 7.915349942898145e-4;
    const PS5: f64 = 3.479331075960212e-5;
    const QS1: f64 = -2.403394911734414;
    const QS2: f64 = 2.0209457602335057;
    const QS3: f64 = -0.6882839716054533;
    const QS4: f64 = 0.07703815055590194;

    let bits = x.to_bits();
    let hx = (bits >> 32) as i32;
    let ix = hx & 0x7fff_ffff;
    if ix >= 0x3ff0_0000 {
        let lx = bits as i32;
        if ((ix - 0x3ff0_0000) | lx) == 0 {
            return x * PIO2_HI + x * PIO2_LO;
        }
        return (x - x) / (x - x);
    }
    if ix < 0x3fe0_0000 {
        if ix < 0x3e40_0000 {
            if 1.0e300 + x > 1.0 {
                return x;
            }
        }
        let t = if ix < 0x3e40_0000 { 0.0 } else { x * x };
        let p = t * (PS0 + t * (PS1 + t * (PS2 + t * (PS3 + t * (PS4 + t * PS5)))));
        let q = 1.0 + t * (QS1 + t * (QS2 + t * (QS3 + t * QS4)));
        let w = p / q;
        return x + x * w;
    }
    let w_one_minus = 1.0 - x.abs();
    let t = w_one_minus * 0.5;
    let p = t * (PS0 + t * (PS1 + t * (PS2 + t * (PS3 + t * (PS4 + t * PS5)))));
    let q = 1.0 + t * (QS1 + t * (QS2 + t * (QS3 + t * QS4)));
    let s = t.sqrt();
    let res = if ix >= 0x3fef_3333 {
        let w = p / q;
        PIO2_HI - (2.0 * (s + s * w) - PIO2_LO)
    } else {
        let w = f64::from_bits(s.to_bits() & 0xffff_ffff_0000_0000);
        let c = (t - w * w) / (s + w);
        let r = p / q;
        let p2 = 2.0 * s * r - (PIO2_LO - 2.0 * c);
        let q2 = PIO4_HI - 2.0 * w;
        PIO4_HI - (p2 - q2)
    };
    if hx > 0 { res } else { -res }
}

#[inline(always)]
fn fastmath_double_high_part(d: f64) -> f64 {
    if d > -FASTMATH_SAFE_MIN && d < FASTMATH_SAFE_MIN {
        return d;
    }
    f64::from_bits(d.to_bits() & 0xffff_ffff_c000_0000)
}

/// Bit-exact port of `org.apache.commons.math3.util.FastMath.toDegrees(double)`.
#[inline(always)]
fn fastmath_to_degrees(x: f64) -> f64 {
    if x.is_infinite() || x == 0.0 {
        return x;
    }
    const A: f64 = 57.2957763671875;
    const B: f64 = 3.145894820876798e-6;
    let xa = fastmath_double_high_part(x);
    let xb = x - xa;
    (((xb * B) + (xb * A)) + (xa * B)) + (xa * A)
}

/// Bit-exact port of `org.apache.commons.math3.util.FastMath.atan(double, double, boolean)`.
#[inline(always)]
fn fastmath_atan_dd(mut xa: f64, mut xb: f64, left_plane: bool) -> f64 {
    if xa == 0.0 {
        return if left_plane { std::f64::consts::PI.copysign(xa) } else { xa };
    }
    let negate = if xa < 0.0 {
        xa = -xa;
        xb = -xb;
        true
    } else {
        false
    };
    if xa > 1.633123935319537e16 {
        return if negate ^ left_plane {
            -std::f64::consts::FRAC_PI_2
        } else {
            std::f64::consts::FRAC_PI_2
        };
    }
    let idx: usize = if xa < 1.0 {
        (((-1.7168146928204135 * xa * xa + 8.0) * xa) + 0.5) as i32 as usize
    } else {
        let one_over_xa = 1.0 / xa;
        ((-((-1.7168146928204135 * one_over_xa * one_over_xa + 8.0) * one_over_xa)) + 13.07) as i32 as usize
    };
    let idx = idx.min(13);
    let ta = f64::from_bits(FASTMATH_TAN_A[idx]);
    let tb = f64::from_bits(FASTMATH_TAN_B[idx]);

    let mut eps_a = xa - ta;
    let mut eps_b = -((eps_a - xa) + ta);
    eps_b += xb - tb;
    let mut temp = eps_a + eps_b;
    eps_b = -((temp - eps_a) - eps_b);
    eps_a = temp;

    temp = xa * 1073741824.0;
    let ya = (xa + temp) - temp;
    let mut yb = (xb + xa) - ya;
    xa = ya;
    xb += yb;

    let (za, zb) = if idx == 0 {
        let denom = 1.0 / (1.0 + (xa + xb) * (ta + tb));
        (eps_a * denom, eps_b * denom)
    } else {
        let mut temp2 = xa * ta;
        let mut za0 = 1.0 + temp2;
        let mut zb0 = -((za0 - 1.0) - temp2);
        temp2 = (xb * ta) + (xa * tb);
        temp = za0 + temp2;
        zb0 += -((temp - za0) - temp2);
        za0 = temp;
        zb0 += xb * tb;

        let ya0 = eps_a / za0;
        temp = ya0 * 1073741824.0;
        let yah = (ya0 + temp) - temp;
        let yal = ya0 - yah;

        temp = za0 * 1073741824.0;
        let zah = (za0 + temp) - temp;
        let zal = za0 - zah;

        let mut yb0 = ((((eps_a - yah * zah) - yah * zal) - yal * zah) - yal * zal) / za0;
        yb0 += ((-eps_a) * zb0) / za0 / za0;
        yb0 += eps_b / za0;
        (ya0, yb0)
    };

    eps_a = za;
    eps_b = zb;
    let eps_a2 = eps_a * eps_a;

    yb = 0.07490822288864472;
    yb = yb * eps_a2 - 0.09088450866185192;
    yb = yb * eps_a2 + 0.11111095942313305;
    yb = yb * eps_a2 - 0.1428571423679182;
    yb = yb * eps_a2 + 0.19999999999923582;
    yb = yb * eps_a2 - 0.33333333333333287;
    yb = yb * eps_a2 * eps_a;

    let mut ya = eps_a;
    temp = ya + yb;
    yb = -((temp - ya) - yb);
    ya = temp;
    yb += eps_b / (1.0 + eps_a * eps_a);

    let eighths = f64::from_bits(FASTMATH_EIGHTHS[idx]);
    let mut za2 = eighths + ya;
    let mut zb2 = -((za2 - eighths) - ya);
    temp = za2 + yb;
    zb2 += -((temp - za2) - yb);
    za2 = temp;

    let mut result = za2 + zb2;
    if left_plane {
        let resultb = -((result - za2) - zb2);
        let pia = 3.141592653589793;
        let pib = 1.2246467991473532e-16;
        za2 = pia - result;
        zb2 = -((za2 - pia) + result);
        zb2 += pib - resultb;
        result = za2 + zb2;
    }
    if negate ^ left_plane {
        result = -result;
    }
    result
}

/// Bit-exact port of `org.apache.commons.math3.util.FastMath.atan2(double, double)` for finite non-zero inputs.
#[inline(always)]
fn fastmath_atan2(y: f64, x: f64) -> f64 {
    if y.is_nan() || x.is_nan() {
        return f64::NAN;
    }
    if y == 0.0 {
        let result = x * y;
        let invx = 1.0 / x;
        let invy = 1.0 / y;
        if invx == 0.0 {
            return if x > 0.0 { y } else { std::f64::consts::PI.copysign(y) };
        }
        if x < 0.0 || invx < 0.0 {
            return if y < 0.0 || invy < 0.0 { -std::f64::consts::PI } else { std::f64::consts::PI };
        }
        return result;
    }
    if x == 0.0 {
        if y > 0.0 || (1.0 / y) > 0.0 {
            return std::f64::consts::FRAC_PI_2;
        }
        if y < 0.0 || (1.0 / y) < 0.0 {
            return -std::f64::consts::FRAC_PI_2;
        }
    }
    let r = y / x;
    if r.is_infinite() {
        return fastmath_atan_dd(r, 0.0, x < 0.0);
    }
    let mut ra = fastmath_double_high_part(r);
    let mut rb = r - ra;
    let xa = fastmath_double_high_part(x);
    let xb = x - xa;
    rb += ((((y - ra * xa) - ra * xb) - rb * xa) - rb * xb) / x;
    let temp = ra + rb;
    rb = -((temp - ra) - rb);
    ra = temp;
    if ra == 0.0 {
        ra = 0.0f64.copysign(y);
    }
    fastmath_atan_dd(ra, rb, x < 0.0)
}

#[inline(always)]
fn clamp_yaw_step(cur_yaw: f64, target_yaw: f64) -> Option<f64> {
    if !cur_yaw.is_finite() || !target_yaw.is_finite() {
        return None;
    }
    let mut delta = target_yaw - cur_yaw;
    if !delta.is_finite() || delta.abs() > 3600.0 {
        return None;
    }
    while delta < -180.0 {
        delta += 360.0;
    }
    while delta > 180.0 {
        delta -= 360.0;
    }
    if delta > 30.0 {
        delta = 30.0;
    } else if delta < -30.0 {
        delta = -30.0;
    }
    Some(cur_yaw + delta)
}

#[inline(always)]
fn horizontal_facing_offset(yaw: f64) -> (i32, i32) {
    let idx = floor_d((yaw * 4.0 / 360.0) + 0.5) & 3;
    match idx {
        0 => (0, 1),  // SOUTH
        1 => (-1, 0), // WEST
        2 => (0, -1), // NORTH
        _ => (1, 0),  // EAST
    }
}

/// Bit-exact match for `Entity.getDirection()` used by `EntitySpider.checkJump`:
/// `double rotation = yaw % 360; if (rotation < 0) rotation += 360.0;`
/// Note: for small negative yaw like `-1e-17`, `-1e-17 + 360.0 == 360.0` in IEEE-754 `f64`,
/// where `Entity.getDirection()` returns `null` (caught by `EntitySpider`'s `try { ... } catch`).
#[inline(always)]
fn spider_direction_offset(yaw: f64) -> Option<(i32, i32)> {
    let mut rotation = yaw % 360.0;
    if rotation < 0.0 {
        rotation += 360.0;
    }
    if (0.0 <= rotation && rotation < 45.0) || (315.0 <= rotation && rotation < 360.0) {
        Some((0, 1)) // SOUTH
    } else if 45.0 <= rotation && rotation < 135.0 {
        Some((-1, 0)) // WEST
    } else if 135.0 <= rotation && rotation < 225.0 {
        Some((0, -1)) // NORTH
    } else if 225.0 <= rotation && rotation < 315.0 {
        Some((1, 0)) // EAST
    } else {
        None
    }
}

#[inline(always)]
fn next_rng(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
    z ^ (z >> 31)
}

#[inline(always)]
fn rand_y_offset(state: &mut u64) -> f64 {
    // Exact match for `Utils.rand(-20.0, 20.0) / 10` -> uniform in [-2.0, 2.0)
    let u = ((next_rng(state) >> 11) as f64) * (1.0 / ((1u64 << 53) as f64));
    -2.0 + 4.0 * u
}

/// Reusable thread-local SoA player buffer for O(1) bbox rejection + SIMD-friendly 4-wide scans.
struct PlayerScanBuf {
    last_world_id: u64,
    last_epoch: u64,
    last_np: usize,
    all_x: Vec<f64>,
    all_y: Vec<f64>,
    all_z: Vec<f64>,
    all_min_x: f64,
    all_max_x: f64,
    all_min_z: f64,
    all_max_z: f64,
    tgt_x: Vec<f64>,
    tgt_y: Vec<f64>,
    tgt_z: Vec<f64>,
    tgt_min_x: f64,
    tgt_max_x: f64,
    tgt_min_z: f64,
    tgt_max_z: f64,
}

impl PlayerScanBuf {
    fn new() -> Self {
        Self {
            last_world_id: 0,
            last_epoch: 0,
            last_np: usize::MAX,
            all_x: Vec::with_capacity(64),
            all_y: Vec::with_capacity(64),
            all_z: Vec::with_capacity(64),
            all_min_x: f64::INFINITY,
            all_max_x: f64::NEG_INFINITY,
            all_min_z: f64::INFINITY,
            all_max_z: f64::NEG_INFINITY,
            tgt_x: Vec::with_capacity(64),
            tgt_y: Vec::with_capacity(64),
            tgt_z: Vec::with_capacity(64),
            tgt_min_x: f64::INFINITY,
            tgt_max_x: f64::NEG_INFINITY,
            tgt_min_z: f64::INFINITY,
            tgt_max_z: f64::NEG_INFINITY,
        }
    }

    fn load_if_stale(&mut self, world_id: u64, epoch: u64, players: &[f64], pflags: &[u32], np: usize) {
        if epoch != 0 && self.last_epoch == epoch && self.last_world_id == world_id && self.last_np == np {
            return;
        }
        self.load(players, pflags, np);
        self.last_world_id = world_id;
        self.last_epoch = epoch;
        self.last_np = np;
    }

    fn load(&mut self, players: &[f64], pflags: &[u32], np: usize) {
        self.all_x.clear();
        self.all_y.clear();
        self.all_z.clear();
        self.tgt_x.clear();
        self.tgt_y.clear();
        self.tgt_z.clear();
        let mut amnx = f64::INFINITY;
        let mut amxx = f64::NEG_INFINITY;
        let mut amnz = f64::INFINITY;
        let mut amxz = f64::NEG_INFINITY;
        let mut tmnx = f64::INFINITY;
        let mut tmxx = f64::NEG_INFINITY;
        let mut tmnz = f64::INFINITY;
        let mut tmxz = f64::NEG_INFINITY;

        for p in 0..np {
            let px = unsafe { *players.get_unchecked(p * 3) };
            let py = unsafe { *players.get_unchecked(p * 3 + 1) };
            let pz = unsafe { *players.get_unchecked(p * 3 + 2) };
            self.all_x.push(px);
            self.all_y.push(py);
            self.all_z.push(pz);
            if px < amnx { amnx = px; }
            if px > amxx { amxx = px; }
            if pz < amnz { amnz = pz; }
            if pz > amxz { amxz = pz; }
            if (unsafe { *pflags.get_unchecked(p) } & PF_TARGETABLE_HOSTILE) != 0 {
                self.tgt_x.push(px);
                self.tgt_y.push(py);
                self.tgt_z.push(pz);
                if px < tmnx { tmnx = px; }
                if px > tmxx { tmxx = px; }
                if pz < tmnz { tmnz = pz; }
                if pz > tmxz { tmxz = pz; }
            }
        }
        self.all_min_x = amnx;
        self.all_max_x = amxx;
        self.all_min_z = amnz;
        self.all_max_z = amxz;
        self.tgt_min_x = tmnx;
        self.tgt_max_x = tmxx;
        self.tgt_min_z = tmnz;
        self.tgt_max_z = tmxz;
    }

    #[inline(always)]
    fn any_in_activation(&self, x0: f64, z0: f64, range_sq: f64, range: f64, last_hit: &mut usize) -> bool {
        let np = self.all_x.len();
        if np == 0 {
            return false;
        }
        // Spatial-locality hint: check the last matching player FIRST (O(1) hit for 99% of nearby mobs!)
        let lh = *last_hit;
        if lh < np {
            let dx = unsafe { *self.all_x.get_unchecked(lh) } - x0;
            let dz = unsafe { *self.all_z.get_unchecked(lh) } - z0;
            if dx * dx + dz * dz < range_sq {
                return true;
            }
        }
        if x0 < self.all_min_x - range || x0 > self.all_max_x + range
            || z0 < self.all_min_z - range || z0 > self.all_max_z + range
        {
            return false;
        }
        let ax = self.all_x.as_slice();
        let az = self.all_z.as_slice();
        let mut p = 0usize;
        while p + 4 <= np {
            unsafe {
                let d0 = { let dx = *ax.get_unchecked(p) - x0; let dz = *az.get_unchecked(p) - z0; dx * dx + dz * dz };
                let d1 = { let dx = *ax.get_unchecked(p + 1) - x0; let dz = *az.get_unchecked(p + 1) - z0; dx * dx + dz * dz };
                let d2 = { let dx = *ax.get_unchecked(p + 2) - x0; let dz = *az.get_unchecked(p + 2) - z0; dx * dx + dz * dz };
                let d3 = { let dx = *ax.get_unchecked(p + 3) - x0; let dz = *az.get_unchecked(p + 3) - z0; dx * dx + dz * dz };
                if d0 < range_sq { *last_hit = p; return true; }
                if d1 < range_sq { *last_hit = p + 1; return true; }
                if d2 < range_sq { *last_hit = p + 2; return true; }
                if d3 < range_sq { *last_hit = p + 3; return true; }
            }
            p += 4;
        }
        while p < np {
            unsafe {
                let dx = *ax.get_unchecked(p) - x0;
                let dz = *az.get_unchecked(p) - z0;
                if dx * dx + dz * dz < range_sq {
                    *last_hit = p;
                    return true;
                }
            }
            p += 1;
        }
        false
    }

    #[inline(always)]
    fn any_target_near(&self, x0: f64, y0: f64, z0: f64, hostile: bool) -> bool {
        let (xs, ys, zs, mnx, mxx, mnz, mxz, r, r_sq) = if hostile {
            (
                self.tgt_x.as_slice(),
                self.tgt_y.as_slice(),
                self.tgt_z.as_slice(),
                self.tgt_min_x,
                self.tgt_max_x,
                self.tgt_min_z,
                self.tgt_max_z,
                16.0f64,
                256.0f64,
            )
        } else {
            (
                self.all_x.as_slice(),
                self.all_y.as_slice(),
                self.all_z.as_slice(),
                self.all_min_x,
                self.all_max_x,
                self.all_min_z,
                self.all_max_z,
                8.0f64,
                64.0f64,
            )
        };
        let n = xs.len();
        if n == 0 || x0 < mnx - r || x0 > mxx + r || z0 < mnz - r || z0 > mxz + r {
            return false;
        }
        let mut p = 0usize;
        while p + 4 <= n {
            unsafe {
                let h0 = { let dx = *xs.get_unchecked(p) - x0; let dz = *zs.get_unchecked(p) - z0; dx * dx + dz * dz };
                let h1 = { let dx = *xs.get_unchecked(p + 1) - x0; let dz = *zs.get_unchecked(p + 1) - z0; dx * dx + dz * dz };
                let h2 = { let dx = *xs.get_unchecked(p + 2) - x0; let dz = *zs.get_unchecked(p + 2) - z0; dx * dx + dz * dz };
                let h3 = { let dx = *xs.get_unchecked(p + 3) - x0; let dz = *zs.get_unchecked(p + 3) - z0; dx * dx + dz * dz };
                if (h0 <= r_sq) | (h1 <= r_sq) | (h2 <= r_sq) | (h3 <= r_sq) {
                    if h0 <= r_sq { let dy = *ys.get_unchecked(p) - y0; if h0 + dy * dy <= r_sq { return true; } }
                    if h1 <= r_sq { let dy = *ys.get_unchecked(p + 1) - y0; if h1 + dy * dy <= r_sq { return true; } }
                    if h2 <= r_sq { let dy = *ys.get_unchecked(p + 2) - y0; if h2 + dy * dy <= r_sq { return true; } }
                    if h3 <= r_sq { let dy = *ys.get_unchecked(p + 3) - y0; if h3 + dy * dy <= r_sq { return true; } }
                }
            }
            p += 4;
        }
        while p < n {
            unsafe {
                let dx = *xs.get_unchecked(p) - x0;
                let dz = *zs.get_unchecked(p) - z0;
                let hsq = dx * dx + dz * dz;
                if hsq <= r_sq {
                    let dy = *ys.get_unchecked(p) - y0;
                    if hsq + dy * dy <= r_sq {
                        return true;
                    }
                }
            }
            p += 1;
        }
        false
    }
}

thread_local! {
    static PLAYER_SCAN_BUF: RefCell<PlayerScanBuf> = RefCell::new(PlayerScanBuf::new());
}

#[inline(always)]
unsafe fn step_walkers_core<const USE_ARCHETYPES: bool>(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    target_ptr: *mut f64,
    follow_pos_ptr: *const f64,
    params_ptr: *const f64,
    yaw_ptr: *mut f64,
    stay_move_ptr: *mut i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    players_ptr: *const f64,
    player_flags_ptr: *const u32,
    n_players: i32,
    players_epoch: u64,
    activation_range_sq: f64,
    world_min_y: i32,
    world_max_y: i32,
    tick_rng_seed: u64,
) -> i32 {
    if world.is_null()
        || n < 0
        || first < 0
        || n_players < 0
        || (n > 0
            && (pos_ptr.is_null()
                || mot_ptr.is_null()
                || bb_ptr.is_null()
                || target_ptr.is_null()
                || (!USE_ARCHETYPES && params_ptr.is_null())
                || yaw_ptr.is_null()
                || stay_move_ptr.is_null()
                || in_flags_ptr.is_null()
                || out_flags_ptr.is_null()))
        || (n_players > 0 && (players_ptr.is_null() || player_flags_ptr.is_null()))
    {
        return -1;
    }
    let count = n as usize;
    if count == 0 {
        return 0;
    }
    let f = first as usize;
    let yaw_stride = if USE_ARCHETYPES { 3usize } else { 1usize };
    let (
        pos_ptr,
        mot_ptr,
        bb_ptr,
        target_ptr,
        follow_pos_ptr,
        params_ptr,
        yaw_ptr,
        stay_move_ptr,
        in_flags_ptr,
        out_flags_ptr,
    ) = unsafe {
        (
            pos_ptr.add(f * 3),
            mot_ptr.add(f * 3),
            bb_ptr.add(f * 6),
            target_ptr.add(f * 3),
            if follow_pos_ptr.is_null() { std::ptr::null() } else { follow_pos_ptr.add(f * 3) },
            if USE_ARCHETYPES { std::ptr::null() } else { params_ptr.add(f * 5) },
            yaw_ptr.add(f * yaw_stride),
            stay_move_ptr.add(f * 2),
            in_flags_ptr.add(f),
            out_flags_ptr.add(f),
        )
    };

    let w = unsafe { &*world };
    let pos = unsafe { std::slice::from_raw_parts_mut(pos_ptr, count * 3) };
    let mot = unsafe { std::slice::from_raw_parts_mut(mot_ptr, count * 3) };
    let bbs = unsafe { std::slice::from_raw_parts_mut(bb_ptr, count * 6) };
    let targets = unsafe { std::slice::from_raw_parts_mut(target_ptr, count * 3) };
    let follow_pos = if follow_pos_ptr.is_null() {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(follow_pos_ptr, count * 3) }
    };
    let params = if USE_ARCHETYPES {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(params_ptr, count * 5) }
    };
    let yaws = unsafe { std::slice::from_raw_parts_mut(yaw_ptr, count * yaw_stride) };
    let stay_move = unsafe { std::slice::from_raw_parts_mut(stay_move_ptr, count * 2) };
    let in_flags = unsafe { std::slice::from_raw_parts(in_flags_ptr, count) };
    let out_flags = unsafe { std::slice::from_raw_parts_mut(out_flags_ptr, count) };
    let np = n_players as usize;
    let players = if np == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(players_ptr, np * 3) }
    };
    let pflags = if np == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(player_flags_ptr, np) }
    };

    PLAYER_SCAN_BUF.with(|pbuf_cell| {
        let mut pbuf = pbuf_cell.borrow_mut();
        pbuf.load_if_stale(w.world_id, players_epoch, players, pflags, np);

        let activation_range = activation_range_sq.sqrt() * (1.0 + 1e-9) + 1e-6;
        let mut last_hit_p = 0usize;
        let mut sc = ChunkCache::new(w);
        let void_y = world_min_y as f64 - 18.0;
        let mut fast_committed = 0i32;

        for i in 0..count {
            let flags = unsafe { *in_flags.get_unchecked(i) };
            let p3 = i * 3;
            let x0 = unsafe { *pos.get_unchecked(p3) };
            let y0 = unsafe { *pos.get_unchecked(p3 + 1) };
            let z0 = unsafe { *pos.get_unchecked(p3 + 2) };

            if y0 <= void_y || !batch_position_in_bounds(x0, y0, z0) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            let arch_idx = if USE_ARCHETYPES {
                let idx = ((flags >> ARCH_SHIFT) & ARCH_MASK) as usize;
                if idx >= ARCHETYPES.len() {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                idx
            } else {
                0
            };
            let (eff_speed, drag_factor, gravity, stop_dist_sq, eye_h) = if USE_ARCHETYPES {
                let a = unsafe { *ARCHETYPES.get_unchecked(arch_idx) };
                (a.speed, a.drag_factor, a.gravity, a.stop_sq, a.eye_height)
            } else {
                let pa5 = i * 5;
                let drag_f32 = unsafe { *params.get_unchecked(pa5 + 1) } as f32;
                (
                    unsafe { *params.get_unchecked(pa5) },
                    (1.0f32 - drag_f32) as f64,
                    unsafe { *params.get_unchecked(pa5 + 2) },
                    unsafe { *params.get_unchecked(pa5 + 3) },
                    unsafe { *params.get_unchecked(pa5 + 4) },
                )
            };

            // 1. O(1)-hint activation range + SIMD bbox target-search check
            let in_range = pbuf.any_in_activation(x0, z0, activation_range_sq, activation_range, &mut last_hit_p);
            let check_target_search = (flags & IN_NEEDS_TARGET_SEARCH) != 0;
            if check_target_search && in_range {
                if (flags & IN_TARGETS_ONLY_PLAYERS) == 0
                    || pbuf.any_target_near(x0, y0, z0, (flags & IN_IS_HOSTILE_MOB) != 0)
                {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
            }

            let bb_base = i * 6;
            let bb = [
                unsafe { *bbs.get_unchecked(bb_base) },
                unsafe { *bbs.get_unchecked(bb_base + 1) },
                unsafe { *bbs.get_unchecked(bb_base + 2) },
                unsafe { *bbs.get_unchecked(bb_base + 3) },
                unsafe { *bbs.get_unchecked(bb_base + 4) },
                unsafe { *bbs.get_unchecked(bb_base + 5) },
            ];
            if !valid_batch_aabb(&bb) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            let fx = floor_d(x0);
            let fy = floor_d(y0);
            let fz = floor_d(z0);
            let center_cx = fx >> 4;
            let center_cz = fz >> 4;
            let Some(center_col) = sc.column(center_cx, center_cz) else {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            };
            let flx = (fx & 15) as usize;
            let flz = (fz & 15) as usize;

            // 2. Complete environmental & hazard probe via DenseSection bitmasks
            if (flags & IN_SUN_SENSITIVE) != 0
                && !center_col.is_shaded_from_sky(flx, fy, flz, world_max_y)
            {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let eye_c = center_col.cell(flx, floor_d(y0 + eye_h), flz);
            if !is_passable_clean(eye_c) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            let ibx0 = floor_d(bb[0]);
            let iby0 = floor_d(bb[1]).max(world_min_y);
            let ibz0 = floor_d(bb[2]);
            let ibx1 = floor_d(bb[3]);
            let iby1 = floor_d(bb[4]).min(world_max_y);
            let ibz1 = floor_d(bb[5]);
            let mut env_clean = true;
            let same_env_chunk = (ibx0 >> 4) == center_cx
                && (ibx1 >> 4) == center_cx
                && (ibz0 >> 4) == center_cz
                && (ibz1 >> 4) == center_cz;
            if ibx0 <= ibx1 && iby0 <= iby1 && ibz0 <= ibz1
                && !(same_env_chunk && center_col.small_box_is_clean(ibx0, iby0, ibz0, ibx1, iby1, ibz1))
            {
                let isy0 = iby0 >> 4;
                let isy1 = iby1 >> 4;
                'env: for bz in ibz0..=ibz1 {
                    let bzf = bz as f64;
                    let z_in = bb[5] > bzf && bb[2] < bzf + 1.0;
                    let cz = bz >> 4;
                    let lz = (bz & 15) as usize;
                    for bx in ibx0..=ibx1 {
                        let bxf = bx as f64;
                        let xz_in = z_in && bb[3] > bxf && bb[0] < bxf + 1.0;
                        let col = if same_env_chunk {
                            center_col
                        } else {
                            match sc.column(bx >> 4, cz) {
                                Some(c) => c,
                                None => {
                                    env_clean = false;
                                    break 'env;
                                }
                            }
                        };
                        let col_idx = (((bx & 15) as usize) << 4) | lz;
                        for sy in isy0..=isy1 {
                            let ly0 = if sy == isy0 { iby0 & 15 } else { 0 };
                            let ly1 = if sy == isy1 { iby1 & 15 } else { 15 };
                            let (dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                            if special != 0 {
                                env_clean = false;
                                break 'env;
                            }
                            if dirty == 0 || !xz_in {
                                continue;
                            }
                            let mut bits = dirty;
                            let base_y = sy << 4;
                            while bits != 0 {
                                let ly = bits.trailing_zeros() as i32;
                                bits &= bits - 1;
                                let byf = (base_y + ly) as f64;
                                if bb[4] > byf && bb[1] < byf + 1.0 {
                                    env_clean = false;
                                    break 'env;
                                }
                            }
                        }
                    }
                }
            }
            if !env_clean {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            // Feet & floor hazard check BEFORE `!in_range` early return so active walkers outside
            // movement range (e.g. custom-named animals standing on Magma/Cactus) still run Java entityBaseTick!
            let feet_c = center_col.cell(flx, fy, flz);
            let down_c = center_col.cell(flx, fy - 1, flz);
            if !is_passable_clean(feet_c)
                || (down_c != CELL_AIR && !is_solid_full(down_c) && down_c != CELL_PASSABLE_DRY)
            {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            // BaseEntity.entityBaseTick moveTime decrement
            let sm2 = i * 2;
            let stay_time_in = unsafe { *stay_move.get_unchecked(sm2) };
            let move_time_in = unsafe { *stay_move.get_unchecked(sm2 + 1) };
            let mut stay_time = stay_time_in;
            let mut move_time = move_time_in;
            if move_time > 0 {
                move_time -= 1;
            }

            // Outside ticking range: entityBaseTick done, updateMove returns null!
            if !in_range {
                let mut of = OUT_FAST_COMMIT
                    | if (flags & IN_ON_GROUND) != 0 {
                        OUT_ON_GROUND
                    } else {
                        0
                    };
                if move_time != move_time_in {
                    stay_move[sm2 + 1] = move_time;
                    of |= OUT_STAY_MOVE_CHANGED;
                }
                out_flags[i] = of;
                fast_committed += 1;
                continue;
            }

            let mut on_ground = (flags & IN_ON_GROUND) != 0;
            if down_c == CELL_AIR {
                on_ground = false;
            }

            let mx_in = unsafe { *mot.get_unchecked(p3) };
            let my_in = unsafe { *mot.get_unchecked(p3 + 1) };
            let mz_in = unsafe { *mot.get_unchecked(p3 + 2) };
            let mut mx = mx_in;
            let mut my = my_in;
            let mut mz = mz_in;
            let y_off = i * yaw_stride;
            let cur_yaw_in = unsafe { *yaws.get_unchecked(y_off) };
            let mut cur_yaw = cur_yaw_in;
            let mut yaw_changed = false;
            let mut target_changed = false;
            let mut follow_head_look = false;
            let mut follow_look_yaw = 0.0f64;
            let mut follow_look_pitch = 0.0f64;

            // 4. Mob AI steering + exact in-Rust 1% rest roll & wander target selection
            let has_follow = (flags & IN_HAS_FOLLOW_TARGET) != 0;
            if has_follow && USE_ARCHETYPES && follow_pos.is_empty() {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let mut has_target = (flags & IN_HAS_TARGET) != 0;
            let (mut tx, mut ty, mut tz) = if has_target {
                (
                    unsafe { *targets.get_unchecked(p3) },
                    unsafe { *targets.get_unchecked(p3 + 1) },
                    unsafe { *targets.get_unchecked(p3 + 2) },
                )
            } else {
                (0.0, 0.0, 0.0)
            };
            let (fx_t, fy_t, fz_t) = if has_follow {
                if !follow_pos.is_empty() {
                    (
                        unsafe { *follow_pos.get_unchecked(p3) },
                        unsafe { *follow_pos.get_unchecked(p3 + 1) },
                        unsafe { *follow_pos.get_unchecked(p3 + 2) },
                    )
                } else {
                    (tx, ty, tz)
                }
            } else {
                (0.0, 0.0, 0.0)
            };

            if (flags & IN_MOB_AI_ENABLED) != 0 {
                if has_follow {
                    if !has_target || !(tx + ty + tz).is_finite() || !(fx_t + fy_t + fz_t).is_finite() {
                        out_flags[i] = OUT_FALLBACK_JAVA;
                        continue;
                    }
                    let fdx = fx_t - x0;
                    let fdy = fy_t - y0;
                    let fdz = fz_t - z0;
                    let follow_dist_sq = fdx * fdx + fdy * fdy + fdz * fdz;
                    let min_pre_sq = if arch_idx == ARCH_CREEPER {
                        20.25
                    } else if matches!(arch_idx, ARCH_RAVAGER | ARCH_HOGLIN | ARCH_WOLF_ADULT | ARCH_WOLF_BABY) {
                        2.89
                    } else if matches!(
                        arch_idx,
                        ARCH_PIGMAN_ANGRY
                            | ARCH_PIGMAN_BABY
                            | ARCH_SPIDER
                            | ARCH_CAVE_SPIDER
                            | ARCH_POLAR_BEAR_ADULT
                            | ARCH_POLAR_BEAR_BABY
                            | ARCH_PIGLIN_BRUTE
                    ) {
                        2.56
                    } else {
                        2.25
                    };
                    if follow_dist_sq > 100.0 || follow_dist_sq <= min_pre_sq {
                        out_flags[i] = OUT_FALLBACK_JAVA;
                        continue;
                    }
                    let dtx = tx - x0;
                    let dty = ty - y0;
                    let dtz = tz - z0;
                    let nav_dist_sq = dtx * dtx + dty * dty + dtz * dtz;
                    let diff = dtx.abs() + dtz.abs();
                    let near_target = stop_dist_sq >= 0.0 && nav_dist_sq <= stop_dist_sq;
                    let near_follow = stop_dist_sq >= 0.0 && follow_dist_sq <= stop_dist_sq;
                    if diff <= 0.001 || stay_time > 0 || near_target || near_follow {
                        mx = 0.0;
                        mz = 0.0;
                    } else {
                        mx = eff_speed * 0.15 * (dtx / diff);
                        mz = eff_speed * 0.15 * (dtz / diff);
                    }
                    if (flags & IN_CAN_ROTATE) != 0 && stay_time <= 0 {
                        if diff > 0.001 {
                            let target_yaw = fastmath_to_degrees(-fastmath_atan2(dtx / diff, dtz / diff));
                            let Some(next_yaw) = clamp_yaw_step(cur_yaw, target_yaw) else {
                                out_flags[i] = OUT_FALLBACK_JAVA;
                                continue;
                            };
                            if next_yaw != cur_yaw_in {
                                cur_yaw = next_yaw;
                                yaw_changed = true;
                            }
                        }
                        if USE_ARCHETYPES && diff != 0.0 {
                            let ldx = x0 - fx_t;
                            let ldy = y0 - fy_t;
                            let ldz = z0 - fz_t;
                            let horiz_sq = ldx * ldx + ldz * ldz;
                            if horiz_sq <= 1e-18 {
                                out_flags[i] = OUT_FALLBACK_JAVA;
                                continue;
                            }
                            let mut lyaw = fdlibm_asin(ldx / horiz_sq.sqrt()) / std::f64::consts::PI * 180.0;
                            let lpitch = if ldy == 0.0 {
                                0.0
                            } else {
                                let lasin = fdlibm_asin(ldy / (horiz_sq + ldy * ldy).sqrt()) / std::f64::consts::PI * 180.0;
                                java_round_f64(lasin) as f64
                            };
                            if ldz > 0.0 {
                                lyaw = -lyaw + 180.0;
                            }
                            follow_look_yaw = lyaw;
                            follow_look_pitch = lpitch;
                            follow_head_look = true;
                        }
                    }
                } else {
                    if (flags & IN_LOOKUP_FOR_TARGET) != 0 && stay_time <= 0 {
                        let mut rng = tick_rng_seed ^ ((i as u64).wrapping_mul(0x517c_c1b7_2722_0a95));
                        let needs_wander = move_time <= 0 || !has_target;
                        let mut cand: Option<(f64, f64)> = None;
                        if needs_wander {
                            let r_dir = next_rng(&mut rng);
                            let wx = (4 + (r_dir % 7)) as f64;
                            let wz = (4 + ((r_dir >> 8) % 7)) as f64;
                            let sx = if (r_dir & (1 << 16)) != 0 { wx } else { -wx };
                            let sz = if (r_dir & (1 << 17)) != 0 { wz } else { -wz };
                            let cand_x = x0 + sx;
                            let cand_z = z0 + sz;
                            let cfx = floor_d(cand_x);
                            let cfz = floor_d(cand_z);
                            let clean = match sc.column(cfx >> 4, cfz >> 4) {
                                Some(cand_col) => {
                                    cand_col.caches_ready
                                        && unsafe { *cand_col.surface_state.get_unchecked((((cfx & 15) << 4) | (cfz & 15)) as usize) } == 0
                                }
                                None => false,
                            };
                            if !clean {
                                out_flags[i] = OUT_FALLBACK_JAVA;
                                continue;
                            }
                            cand = Some((cand_x, cand_z));
                        }
                        if next_rng(&mut rng) % 100 == 0 {
                            stay_time = 80 + (next_rng(&mut rng) % 121) as i32;
                            let r_dir = next_rng(&mut rng);
                            let wx = (4 + (r_dir % 7)) as f64;
                            let wz = (4 + ((r_dir >> 8) % 7)) as f64;
                            let sx = if (r_dir & (1 << 16)) != 0 { wx } else { -wx };
                            let sz = if (r_dir & (1 << 17)) != 0 { wz } else { -wz };
                            tx = x0 + sx;
                            ty = y0 + rand_y_offset(&mut rng);
                            tz = z0 + sz;
                            has_target = true;
                            target_changed = true;
                        } else if let Some((cand_x, cand_z)) = cand {
                            stay_time = 0;
                            move_time = 80 + (next_rng(&mut rng) % 121) as i32;
                            tx = cand_x;
                            ty = y0 + rand_y_offset(&mut rng);
                            tz = cand_z;
                            has_target = true;
                            target_changed = true;
                        }
                    }

                    if has_target {
                        let dtx = tx - x0;
                        let dty = ty - y0;
                        let dtz = tz - z0;
                        let diff = dtx.abs() + dtz.abs();
                        let dist_sq = dtx * dtx + dty * dty + dtz * dtz;
                        let near_target = stop_dist_sq >= 0.0 && dist_sq <= stop_dist_sq;
                        if diff <= 0.001 || stay_time > 0 || near_target {
                            mx = 0.0;
                            mz = 0.0;
                        } else {
                            mx = eff_speed * 0.15 * (dtx / diff);
                            mz = eff_speed * 0.15 * (dtz / diff);
                        }
                        if (flags & IN_CAN_ROTATE) != 0 && stay_time <= 0 && diff > 0.001 {
                            let target_yaw = fastmath_to_degrees(-fastmath_atan2(dtx / diff, dtz / diff));
                            let Some(next_yaw) = clamp_yaw_step(cur_yaw, target_yaw) else {
                                out_flags[i] = OUT_FALLBACK_JAVA;
                                continue;
                            };
                            // BaseEntity.turnBodyTowards always invokes setBothYaw(yaw + delta), which
                            // synchronizes headYaw = yaw even when delta == 0 (next_yaw == cur_yaw).
                            cur_yaw = next_yaw;
                            yaw_changed = true;
                        }
                    }
                }
            }

            // 5. checkJump(dx, dz) inside WorldMirror
            let mut is_jump = false;
            let head_swim_y = if my == gravity * 2.0 { y0 as i32 } else { (y0 + 0.8) as i32 };
            let head_swim_c = center_col.cell(flx, head_swim_y, flz);
            if !is_passable_clean(head_swim_c) && !is_solid_full(head_swim_c) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            if USE_ARCHETYPES && arch_idx == ARCH_SPIDER {
                // EntitySpider.checkJump overrides EntityWalking.checkJump: when motionY != gravity * 2,
                // probes `(floor(x + dx) + dir.xOffset, (int) y, floor(z + dz) + dir.zOffset)` regardless
                // of `onGround`, `stayTime`, or `dx == 0 && dz == 0`, climbing walls with `gravity * 3`.
                if my != gravity * 2.0 {
                    if let Some((face_dx, face_dz)) = spider_direction_offset(cur_yaw) {
                        let dir_x = floor_d(x0 + mx) + face_dx;
                        let dir_y = y0 as i32;
                        let dir_z = floor_d(z0 + mz) + face_dz;
                        if dir_y < world_min_y || dir_y > world_max_y {
                            out_flags[i] = OUT_FALLBACK_JAVA;
                            continue;
                        }
                        let dir_c = if (dir_x >> 4) == center_cx && (dir_z >> 4) == center_cz {
                            center_col.cell((dir_x & 15) as usize, dir_y, (dir_z & 15) as usize)
                        } else {
                            sc.cell(dir_x, dir_y, dir_z)
                        };
                        if dir_c == CELL_SPECIAL_FALLBACK {
                            out_flags[i] = OUT_FALLBACK_JAVA;
                            continue;
                        }
                        if !is_passable_clean(dir_c) {
                            my = (0.08f32 * 3.0f32) as f64;
                            is_jump = true;
                        }
                    }
                }
            } else if my != gravity * 2.0 && on_ground && stay_time <= 0 && (mx != 0.0 || mz != 0.0) {
                let that_x = floor_d(x0 + mx);
                let that_y = y0 as i32;
                let that_z = floor_d(z0 + mz);
                let (face_dx, face_dz) = horizontal_facing_offset(cur_yaw);
                let block_x = that_x + face_dx;
                let block_y = that_y;
                let block_z = that_z + face_dz;
                let that_c = if (that_x >> 4) == center_cx && (that_z >> 4) == center_cz {
                    center_col.cell((that_x & 15) as usize, that_y, (that_z & 15) as usize)
                } else {
                    sc.cell(that_x, that_y, that_z)
                };
                let block_col = if (block_x >> 4) == center_cx && (block_z >> 4) == center_cz {
                    Some(center_col)
                } else {
                    sc.column(block_x >> 4, block_z >> 4)
                };
                let (blx, blz) = ((block_x & 15) as usize, (block_z & 15) as usize);
                let block_c = match block_col {
                    Some(c) => c.cell(blx, block_y, blz),
                    None => CELL_SPECIAL_FALLBACK,
                };
                if that_c == CELL_SPECIAL_FALLBACK || block_c == CELL_SPECIAL_FALLBACK {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                let bcol = block_col.unwrap();
                if !has_follow {
                    let front_down_c = bcol.cell(blx, block_y - 1, blz);
                    if front_down_c == CELL_SPECIAL_FALLBACK {
                        out_flags[i] = OUT_FALLBACK_JAVA;
                        continue;
                    }
                    if !is_solid_full(front_down_c) && !is_solid_full(block_c) {
                        let front_down2_c = bcol.cell(blx, block_y - 2, blz);
                        if front_down2_c == CELL_SPECIAL_FALLBACK {
                            out_flags[i] = OUT_FALLBACK_JAVA;
                            continue;
                        }
                        if !is_solid_full(front_down2_c) {
                            stay_time = 10;
                        }
                    }
                }
                if stay_time <= 0 && is_solid_full(block_c) {
                    let up_c = bcol.cell(blx, block_y + 1, blz);
                    let that_up_c = if (that_x >> 4) == center_cx && (that_z >> 4) == center_cz {
                        center_col.cell((that_x & 15) as usize, that_y + 2, (that_z & 15) as usize)
                    } else {
                        sc.cell(that_x, that_y + 2, that_z)
                    };
                    if up_c == CELL_SPECIAL_FALLBACK || that_up_c == CELL_SPECIAL_FALLBACK {
                        out_flags[i] = OUT_FALLBACK_JAVA;
                        continue;
                    }
                    if is_passable_clean(up_c) && is_passable_clean(that_up_c) {
                        if my <= gravity * 4.0 {
                            my = gravity * 4.0;
                        } else if my <= gravity * 8.0 {
                            my = gravity * 8.0;
                        } else {
                            my += gravity * 0.25;
                        }
                        is_jump = true;
                    }
                }
            }

            // 6. Exact float-widened friction + BaseEntity.move (X -> Z -> Y clip)
            let mut x1 = x0;
            let mut y1 = y0;
            let mut z1 = z0;
            let mut new_bb = bb;
            let mut collided_h = false;
            let mut collided_v = false;
            let mut moved = false;
            let mut fall_reset = false;

            let was_staying = stay_time > 0;
            let (step_dx, step_dy, step_dz) = if was_staying {
                stay_time -= 1;
                (0.0, my, 0.0)
            } else {
                if on_ground && (mx != 0.0 || mz != 0.0) {
                    let friction = drag_factor * friction_for_cell(down_c);
                    mx *= friction;
                    mz *= friction;
                }
                (mx, my, mz)
            };

            // BaseEntity.move(dx, dy, dz) kills non-flying mobs and returns false whenever dy < -10 || dy > 10.
            if !(step_dy >= -10.0 && step_dy <= 10.0) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            if step_dx != 0.0 || step_dy != 0.0 || step_dz != 0.0 {
                let before_x = x0 + step_dx;
                let before_z = z0 + step_dz;
                let Some((cdx, cdy, cdz, clipped_bb)) = clip_aabb_in_mirror(
                    &mut sc,
                    bb,
                    step_dx,
                    step_dy,
                    step_dz,
                    false,
                    world_min_y,
                    world_max_y,
                ) else {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                };
                x1 = x0 + cdx;
                y1 = y0 + cdy;
                z1 = z0 + cdz;
                new_bb = clipped_bb;
                moved = true;

                collided_v = step_dy != cdy;
                collided_h = step_dx != cdx || step_dz != cdz;
                on_ground = collided_v && step_dy < 0.0;
                if on_ground {
                    fall_reset = true;
                }
                if !was_staying && (before_x != x1 || before_z != z1) && !is_jump {
                    move_time -= 90;
                }
            }

            // Post-move attack/swell parity guard: if a chasing mob enters melee/fuse range of its live
            // followTarget after moving, fall back to Java BEFORE mutating outputs so attackEntity/swell runs.
            if has_follow {
                if !(fx_t + fy_t + fz_t).is_finite() {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                let pdx = fx_t - x1;
                let pdy = fy_t - y1;
                let pdz = fz_t - z1;
                let min_post_sq = if USE_ARCHETYPES && arch_idx == ARCH_CREEPER {
                    16.05
                } else if USE_ARCHETYPES && matches!(arch_idx, ARCH_RAVAGER | ARCH_HOGLIN | ARCH_WOLF_ADULT | ARCH_WOLF_BABY) {
                    1.55
                } else if USE_ARCHETYPES
                    && matches!(
                        arch_idx,
                        ARCH_PIGMAN_ANGRY
                            | ARCH_PIGMAN_BABY
                            | ARCH_SPIDER
                            | ARCH_CAVE_SPIDER
                            | ARCH_POLAR_BEAR_ADULT
                            | ARCH_POLAR_BEAR_BABY
                            | ARCH_PIGLIN_BRUTE
                    )
                {
                    1.45
                } else {
                    1.05
                };
                if pdx * pdx + pdy * pdy + pdz * pdz <= min_post_sq {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
            }

            // 7. Gravity update
            if !is_jump {
                if on_ground {
                    my = 0.0;
                } else if my > -gravity * 4.0 {
                    let hx = floor_d(x1);
                    let hy = (y1 + 0.8) as i32;
                    let hz = floor_d(z1);
                    let hc = sc.cell(hx, hy, hz);
                    if hc == CELL_SPECIAL_FALLBACK {
                        out_flags[i] = OUT_FALLBACK_JAVA;
                        continue;
                    }
                    my -= gravity;
                } else {
                    my -= gravity;
                }
            }

            if mx.abs() < 0.00001 {
                mx = 0.0;
            }
            if mz.abs() < 0.00001 {
                mz = 0.0;
            }

            // Commit outputs to SoA buffers (only write changed fields)
            let pos_changed = moved && (x1 != x0 || y1 != y0 || z1 != z0);
            if pos_changed {
                pos[p3] = x1;
                pos[p3 + 1] = y1;
                pos[p3 + 2] = z1;
                bbs[bb_base..bb_base + 6].copy_from_slice(&new_bb);
            }
            let mot_changed = mx != mx_in || my != my_in || mz != mz_in;
            if mot_changed {
                mot[p3] = mx;
                mot[p3 + 1] = my;
                mot[p3 + 2] = mz;
            }
            if yaw_changed {
                yaws[y_off] = cur_yaw;
            }
            if follow_head_look {
                yaws[y_off + 1] = follow_look_yaw;
                yaws[y_off + 2] = follow_look_pitch;
            }
            let mut animal_look = false;
            if USE_ARCHETYPES && !has_follow && has_target && matches!(arch_idx, 1..=8 | 11..=13 | 27..=40 | 45..=54) {
                let ldx = x1 - tx;
                let ldy = y1 - ty;
                let ldz = z1 - tz;
                let horiz_sq = ldx * ldx + ldz * ldz;
                if horiz_sq > 1e-18 {
                    let mut lyaw = fdlibm_asin(ldx / horiz_sq.sqrt()) / std::f64::consts::PI * 180.0;
                    let lpitch = if ldy == 0.0 {
                        0.0
                    } else {
                        let lasin = fdlibm_asin(ldy / (horiz_sq + ldy * ldy).sqrt()) / std::f64::consts::PI * 180.0;
                        java_round_f64(lasin) as f64
                    };
                    if ldz > 0.0 {
                        lyaw = -lyaw + 180.0;
                    }
                    yaws[y_off + 1] = lyaw;
                    yaws[y_off + 2] = lpitch;
                    animal_look = true;
                }
            }
            if target_changed {
                targets[p3] = tx;
                targets[p3 + 1] = ty;
                targets[p3 + 2] = tz;
            }
            let stay_move_changed = stay_time != stay_time_in || move_time != move_time_in;
            if stay_move_changed {
                stay_move[sm2] = stay_time;
                stay_move[sm2 + 1] = move_time;
            }

            let chunk_changed = pos_changed && ((floor_d(x1) >> 4) != center_cx || (floor_d(z1) >> 4) != center_cz);
            let mut of = OUT_FAST_COMMIT | OUT_IN_TICKING_RANGE;
            if on_ground { of |= OUT_ON_GROUND; }
            if collided_h { of |= OUT_COLLIDED_H; }
            if collided_v { of |= OUT_COLLIDED_V; }
            if moved { of |= OUT_MOVED; }
            if chunk_changed { of |= OUT_CHUNK_CHANGED; }
            if yaw_changed { of |= OUT_YAW_CHANGED; }
            if fall_reset { of |= OUT_FALL_RESET; }
            if target_changed { of |= OUT_TARGET_CHANGED; }
            if pos_changed { of |= OUT_POS_CHANGED; }
            if mot_changed { of |= OUT_MOT_CHANGED; }
            if stay_move_changed { of |= OUT_STAY_MOVE_CHANGED; }
            if animal_look { of |= OUT_ANIMAL_LOOK; }
            if follow_head_look { of |= OUT_FOLLOW_HEAD_LOOK; }
            out_flags[i] = of;
            fast_committed += 1;
        }

        fast_committed
    })
}

ffi_export! { -1;
/// Single-call SoA batch walker step engine (v1 — explicit `params` array).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_step_walkers_batch(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    target_ptr: *mut f64,
    params_ptr: *const f64,
    yaw_ptr: *mut f64,
    stay_move_ptr: *mut i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    players_ptr: *const f64,
    player_flags_ptr: *const u32,
    n_players: i32,
    activation_range_sq: f64,
    world_min_y: i32,
    world_max_y: i32,
    tick_rng_seed: u64,
) -> i32 {
    unsafe {
        step_walkers_core::<false>(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, target_ptr, std::ptr::null(), params_ptr,
            yaw_ptr, stay_move_ptr, in_flags_ptr, out_flags_ptr,
            players_ptr, player_flags_ptr, n_players, 0,
            activation_range_sq, world_min_y, world_max_y, tick_rng_seed,
        )
    }
}
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi1,bmi2")]
unsafe fn step_walkers_v3_avx2(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    target_ptr: *mut f64,
    follow_pos_ptr: *const f64,
    yaw_ptr: *mut f64,
    stay_move_ptr: *mut i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    players_ptr: *const f64,
    player_flags_ptr: *const u32,
    n_players: i32,
    players_epoch: u64,
    activation_range_sq: f64,
    world_min_y: i32,
    world_max_y: i32,
    tick_rng_seed: u64,
) -> i32 {
    unsafe {
        step_walkers_core::<true>(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, target_ptr, follow_pos_ptr, std::ptr::null(),
            yaw_ptr, stay_move_ptr, in_flags_ptr, out_flags_ptr,
            players_ptr, player_flags_ptr, n_players, players_epoch,
            activation_range_sq, world_min_y, world_max_y, tick_rng_seed,
        )
    }
}

ffi_export! { -1;
/// Compact SoA batch walker step engine (v2 — archetype packed in `in_flags[16..23]`,
/// zero `params` traffic, cached `PlayerScanBuf` across fragmented calls via `players_epoch`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_step_walkers_batch_v2(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    target_ptr: *mut f64,
    yaw_ptr: *mut f64,
    stay_move_ptr: *mut i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    players_ptr: *const f64,
    player_flags_ptr: *const u32,
    n_players: i32,
    players_epoch: u64,
    activation_range_sq: f64,
    world_min_y: i32,
    world_max_y: i32,
    tick_rng_seed: u64,
) -> i32 {
    unsafe {
        nukkit_sim_step_walkers_batch_v3(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, target_ptr, std::ptr::null(),
            yaw_ptr, stay_move_ptr, in_flags_ptr, out_flags_ptr,
            players_ptr, player_flags_ptr, n_players, players_epoch,
            activation_range_sq, world_min_y, world_max_y, tick_rng_seed,
        )
    }
}
}

ffi_export! { -1;
/// Compact SoA batch walker step engine (v3 — adds `follow_pos_ptr` for live creature chase
/// distinct from navigation waypoint `target_ptr`, plus `ARCH_ZOMBIE_BABY` and `OUT_FOLLOW_HEAD_LOOK`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_step_walkers_batch_v3(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    target_ptr: *mut f64,
    follow_pos_ptr: *const f64,
    yaw_ptr: *mut f64,
    stay_move_ptr: *mut i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    players_ptr: *const f64,
    player_flags_ptr: *const u32,
    n_players: i32,
    players_epoch: u64,
    activation_range_sq: f64,
    world_min_y: i32,
    world_max_y: i32,
    tick_rng_seed: u64,
) -> i32 {
    #[cfg(target_arch = "x86_64")]
    if std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
    {
        return unsafe {
            step_walkers_v3_avx2(
                world, first, n, pos_ptr, mot_ptr, bb_ptr, target_ptr, follow_pos_ptr,
                yaw_ptr, stay_move_ptr, in_flags_ptr, out_flags_ptr,
                players_ptr, player_flags_ptr, n_players, players_epoch,
                activation_range_sq, world_min_y, world_max_y, tick_rng_seed,
            )
        };
    }
    unsafe {
        step_walkers_core::<true>(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, target_ptr, follow_pos_ptr, std::ptr::null(),
            yaw_ptr, stay_move_ptr, in_flags_ptr, out_flags_ptr,
            players_ptr, player_flags_ptr, n_players, players_epoch,
            activation_range_sq, world_min_y, world_max_y, tick_rng_seed,
        )
    }
}
}

// ---------- Batch Dropped Item (EntityItem) & Magnetic XP Orb (EntityXPOrb) Kernel ----------

pub const IN_PICKUP_ON_GROUND: u32 = 1 << 0;
pub const IN_PICKUP_IS_XPORB: u32 = 1 << 1;
pub const IN_PICKUP_HAS_ATTRACT: u32 = 1 << 2;
pub const IN_PICKUP_HAS_VIEWERS: u32 = 1 << 3;

pub const OUT_PICKUP_KEEP_SCHEDULED: u32 = 1 << 16;

unsafe fn step_pickups_core(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    attract_ptr: *const f64,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    if world.is_null() || first < 0 || n < 0 || world_min_y > world_max_y {
        return -1;
    }
    if n == 0 {
        return 0;
    }
    if pos_ptr.is_null()
        || mot_ptr.is_null()
        || bb_ptr.is_null()
        || y_size_ptr.is_null()
        || in_flags_ptr.is_null()
        || out_flags_ptr.is_null()
    {
        return -1;
    }

    let w = unsafe { &*world };
    let base = first as usize;
    let count = n as usize;
    let pos = unsafe { std::slice::from_raw_parts_mut(pos_ptr.add(base * 3), count * 3) };
    let mot = unsafe { std::slice::from_raw_parts_mut(mot_ptr.add(base * 3), count * 3) };
    let bbs = unsafe { std::slice::from_raw_parts_mut(bb_ptr.add(base * 6), count * 6) };
    let y_sizes = unsafe { std::slice::from_raw_parts_mut(y_size_ptr.add(base), count) };
    let attract = if attract_ptr.is_null() {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(attract_ptr.add(base * 3), count * 3) }
    };
    let in_flags = unsafe { std::slice::from_raw_parts(in_flags_ptr.add(base), count) };
    let out_flags = unsafe { std::slice::from_raw_parts_mut(out_flags_ptr.add(base), count) };

    const GRAV_PICKUP: f64 = 0.04f32 as f64;
    const DRAG_F32_WIDENED: f64 = (1.0f32 - 0.02f32) as f64;
    const DRAG_XPORB_HORIZ: f64 = 1.0f64 - (0.02f32 as f64);

    let mut sc = ChunkCache::new(w);
    let item_void_y = world_min_y as f64 - 16.0;
    let orb_void_y = world_min_y as f64 - 18.0;
    let mut fast_committed = 0i32;

    for i in 0..count {
        let flags = unsafe { *in_flags.get_unchecked(i) };
        let is_xporb = (flags & IN_PICKUP_IS_XPORB) != 0;
        let p3 = i * 3;
        let x0 = unsafe { *pos.get_unchecked(p3) };
        let y0 = unsafe { *pos.get_unchecked(p3 + 1) };
        let z0 = unsafe { *pos.get_unchecked(p3 + 2) };
        let void_y = if is_xporb { orb_void_y } else { item_void_y };

        if y0 <= void_y || !batch_position_in_bounds(x0, y0, z0) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let b6 = i * 6;
        let bb = [
            unsafe { *bbs.get_unchecked(b6) },
            unsafe { *bbs.get_unchecked(b6 + 1) },
            unsafe { *bbs.get_unchecked(b6 + 2) },
            unsafe { *bbs.get_unchecked(b6 + 3) },
            unsafe { *bbs.get_unchecked(b6 + 4) },
            unsafe { *bbs.get_unchecked(b6 + 5) },
        ];
        if !valid_batch_aabb(&bb) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let fx = floor_d(x0);
        let fy = floor_d(y0);
        let fz = floor_d(z0);
        if fy < world_min_y || fy > world_max_y {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let center_cx = fx >> 4;
        let center_cz = fz >> 4;
        let Some(center_col) = sc.column(center_cx, center_cz) else {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        };
        let flx = (fx & 15) as usize;
        let flz = (fz & 15) as usize;

        // Feet & obstruction center cell must be passable clean (no solid push-out, no liquid/hazard)
        if !is_passable_clean(center_col.cell(flx, fy, flz)) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        // EntityItem.updateLiquidMovement also probes truncated `(int) x, (int) bb.maxY, (int) z`
        if !is_xporb {
            let tx = x0 as i32;
            let ty = bb[4] as i32;
            let tz = z0 as i32;
            if ty < world_min_y || ty > world_max_y {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let top_c = if (tx >> 4) == center_cx && (tz >> 4) == center_cz {
                center_col.cell((tx & 15) as usize, ty, (tz & 15) as usize)
            } else {
                sc.cell(tx, ty, tz)
            };
            if top_c == CELL_SPECIAL_FALLBACK {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
        }

        // Probe expanded 0.6-block neighborhood for any CELL_SPECIAL_FALLBACK (portals, fire, lava,
        // water, hoppers, plates, fences/walls overhang, cobwebs, berry bushes, layer-1 waterlogging)
        // AND verify zero solid blocks overlap `bb` itself (so checkBlockCollision & checkObstruction are no-ops).
        let mx_in = unsafe { *mot.get_unchecked(p3) };
        let my_in = unsafe { *mot.get_unchecked(p3 + 1) };
        let mz_in = unsafe { *mot.get_unchecked(p3 + 2) };
        if !(mx_in + my_in + mz_in).is_finite()
            || mx_in.abs() > 2.0
            || my_in.abs() > 4.0
            || mz_in.abs() > 2.0
        {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let exp_x = 0.5f64.max(mx_in.abs() + 0.3);
        let exp_y = 0.5f64.max(my_in.abs() + 0.3);
        let exp_z = 0.5f64.max(mz_in.abs() + 0.3);
        let ibx0 = floor_d(bb[0] - exp_x);
        let iby0 = floor_d(bb[1] - exp_y).max(world_min_y);
        let ibz0 = floor_d(bb[2] - exp_z);
        let ibx1 = floor_d(bb[3] + exp_x);
        let iby1 = floor_d(bb[4] + exp_y).min(world_max_y);
        let ibz1 = floor_d(bb[5] + exp_z);
        let mut env_clean = true;
        if ibx0 <= ibx1 && iby0 <= iby1 && ibz0 <= ibz1 {
            let isy0 = iby0 >> 4;
            let isy1 = iby1 >> 4;
            let same_env_chunk = (ibx0 >> 4) == center_cx
                && (ibx1 >> 4) == center_cx
                && (ibz0 >> 4) == center_cz
                && (ibz1 >> 4) == center_cz;
            'penv: for bz in ibz0..=ibz1 {
                let bzf = bz as f64;
                let z_in = bb[5] > bzf && bb[2] < bzf + 1.0;
                let cz = bz >> 4;
                let lz = (bz & 15) as usize;
                for bx in ibx0..=ibx1 {
                    let bxf = bx as f64;
                    let xz_in = z_in && bb[3] > bxf && bb[0] < bxf + 1.0;
                    let col = if same_env_chunk {
                        center_col
                    } else {
                        match sc.column(bx >> 4, cz) {
                            Some(c) => c,
                            None => {
                                env_clean = false;
                                break 'penv;
                            }
                        }
                    };
                    let col_idx = (((bx & 15) as usize) << 4) | lz;
                    for sy in isy0..=isy1 {
                        let ly0 = if sy == isy0 { iby0 & 15 } else { 0 };
                        let ly1 = if sy == isy1 { iby1 & 15 } else { 15 };
                        let (dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                        if special != 0 {
                            env_clean = false;
                            break 'penv;
                        }
                        if dirty == 0 || !xz_in {
                            continue;
                        }
                        let mut bits = dirty;
                        let base_y = sy << 4;
                        while bits != 0 {
                            let ly = bits.trailing_zeros() as i32;
                            bits &= bits - 1;
                            let byf = (base_y + ly) as f64;
                            if bb[4] > byf && bb[1] < byf + 1.0 {
                                env_clean = false;
                                break 'penv;
                            }
                        }
                    }
                }
            }
        }
        if !env_clean {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let mut on_ground = (flags & IN_PICKUP_ON_GROUND) != 0;
        let mut mx = mx_in;
        let mut my = my_in;
        let mut mz = mz_in;

        if is_xporb {
            if !on_ground {
                my -= GRAV_PICKUP;
            }
            if (flags & IN_PICKUP_HAS_ATTRACT) != 0 {
                if attract.is_empty() {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                let ax = unsafe { *attract.get_unchecked(p3) };
                let ay = unsafe { *attract.get_unchecked(p3 + 1) };
                let az = unsafe { *attract.get_unchecked(p3 + 2) };
                let dx = (ax - x0) / 8.0;
                let dy = (ay - y0) / 8.0;
                let dz = (az - z0) / 8.0;
                let d = (dx * dx + dy * dy + dz * dz).sqrt();
                if !d.is_finite() {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                let diff = 1.0 - d;
                if diff > 0.0 {
                    if d == 0.0 {
                        // Exact center overlap produces NaN in Java; delegate edge case to Java
                        out_flags[i] = OUT_FALLBACK_JAVA;
                        continue;
                    }
                    let diff2 = diff * diff;
                    mx += dx / d * diff2 * 0.1;
                    my += dy / d * diff2 * 0.1;
                    mz += dz / d * diff2 * 0.1;
                }
            }
        } else {
            my -= GRAV_PICKUP;
        }

        let ys_in_f32 = unsafe { *y_sizes.get_unchecked(i) } as f32;
        let mut ys_f32 = ys_in_f32;
        let mut x1 = x0;
        let mut y1 = y0;
        let mut z1 = z0;
        let mut new_bb = bb;
        let mut collided_h = false;
        let mut collided_v = false;
        let mut moved = false;

        if mx == 0.0 && my == 0.0 && mz == 0.0 {
            let sup_y = floor_d(y0 - 1.0);
            if sup_y < world_min_y || sup_y > world_max_y {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let sup_c = center_col.cell(flx, sup_y, flz);
            if sup_c == CELL_SPECIAL_FALLBACK {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            on_ground = is_solid_full(sup_c);
        } else {
            if !(mx + my + mz).is_finite() || mx.abs() > 10.0 || my.abs() > 10.0 || mz.abs() > 10.0 {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let mov_x = mx;
            let mov_y = my;
            let mov_z = mz;
            ys_f32 = ((ys_f32 as f64) * 0.4f64) as f32;
            let Some((cdx, cdy, cdz, clipped_bb)) = clip_aabb_in_mirror(
                &mut sc,
                bb,
                mov_x,
                mov_y,
                mov_z,
                true,
                world_min_y,
                world_max_y,
            ) else {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            };
            x1 = (clipped_bb[0] + clipped_bb[3]) * 0.5;
            y1 = clipped_bb[1] - (ys_f32 as f64);
            z1 = (clipped_bb[2] + clipped_bb[5]) * 0.5;
            let dst_cx = floor_d(x1) >> 4;
            let dst_cz = floor_d(z1) >> 4;
            if (dst_cx != center_cx || dst_cz != center_cz) && sc.column(dst_cx, dst_cz).is_none() {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            new_bb = clipped_bb;
            moved = true;
            collided_v = mov_y != cdy;
            collided_h = mov_x != cdx || mov_z != cdz;
            on_ground = collided_v && mov_y < 0.0;
            if mov_x != cdx {
                mx = 0.0;
            }
            if mov_y != cdy {
                my = 0.0;
            }
            if mov_z != cdz {
                mz = 0.0;
            }
        }

        let mut friction = if is_xporb { DRAG_XPORB_HORIZ } else { DRAG_F32_WIDENED };
        if is_xporb {
            if on_ground && (mx.abs() > 0.00001 || mz.abs() > 0.00001) {
                // EntityXPOrb.supportFriction probes `(floor(x), floor(y - 1), floor(z) - 1)`
                let sfx = floor_d(x1);
                let sfy = floor_d(y1 - 1.0);
                let sfz = floor_d(z1) - 1;
                if sfy < world_min_y || sfy > world_max_y {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                let sfc = if (sfx >> 4) == center_cx && (sfz >> 4) == center_cz {
                    center_col.cell((sfx & 15) as usize, sfy, (sfz & 15) as usize)
                } else {
                    sc.cell(sfx, sfy, sfz)
                };
                if sfc == CELL_SPECIAL_FALLBACK {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                friction = friction_for_cell(sfc) * friction;
            }
        } else if mx.abs() > 0.00001 || mz.abs() > 0.00001 {
            let sfx = floor_d(x1);
            let sfy = floor_d(y1 - 1.0);
            let sfz = floor_d(z1);
            if sfy < world_min_y || sfy > world_max_y {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let sfc = if (sfx >> 4) == center_cx && (sfz >> 4) == center_cz {
                center_col.cell((sfx & 15) as usize, sfy, (sfz & 15) as usize)
            } else {
                sc.cell(sfx, sfy, sfz)
            };
            if sfc == CELL_SPECIAL_FALLBACK {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            if on_ground {
                friction *= friction_for_cell(sfc);
            }
        }

        mx *= friction;
        my *= DRAG_F32_WIDENED;
        mz *= friction;
        if on_ground {
            my *= -0.5;
        }
        // Entity.updateMovement() clamps strictly `< 0.00001` horizontal motion BEFORE onUpdate's `> 0.00001` return check!
        if mx.abs() < 0.00001 {
            mx = 0.0;
        }
        if mz.abs() < 0.00001 {
            mz = 0.0;
        }
        let keep_scheduled = !on_ground || mx.abs() > 0.00001 || my.abs() > 0.00001 || mz.abs() > 0.00001;

        let pos_changed = moved
            && (x1.to_bits() != x0.to_bits()
                || y1.to_bits() != y0.to_bits()
                || z1.to_bits() != z0.to_bits()
                || new_bb != bb);
        if pos_changed {
            pos[p3] = x1;
            pos[p3 + 1] = y1;
            pos[p3 + 2] = z1;
            bbs[b6..b6 + 6].copy_from_slice(&new_bb);
        }
        if ys_f32.to_bits() != ys_in_f32.to_bits() {
            y_sizes[i] = ys_f32 as f64;
        }
        let mot_changed = mx.to_bits() != mx_in.to_bits()
            || my.to_bits() != my_in.to_bits()
            || mz.to_bits() != mz_in.to_bits();
        if mot_changed {
            mot[p3] = mx;
            mot[p3 + 1] = my;
            mot[p3 + 2] = mz;
        }

        let chunk_changed = moved && ((floor_d(x1) >> 4) != center_cx || (floor_d(z1) >> 4) != center_cz);
        let mut of = OUT_FAST_COMMIT | OUT_IN_TICKING_RANGE;
        if on_ground { of |= OUT_ON_GROUND; }
        if collided_h { of |= OUT_COLLIDED_H; }
        if collided_v { of |= OUT_COLLIDED_V; }
        if moved { of |= OUT_MOVED; }
        if chunk_changed { of |= OUT_CHUNK_CHANGED; }
        if pos_changed { of |= OUT_POS_CHANGED; }
        if mot_changed { of |= OUT_MOT_CHANGED; }
        if keep_scheduled { of |= OUT_PICKUP_KEEP_SCHEDULED; }
        out_flags[i] = of;
        fast_committed += 1;
    }

    fast_committed
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi1,bmi2")]
unsafe fn step_pickups_avx2(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    attract_ptr: *const f64,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    unsafe {
        step_pickups_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, attract_ptr,
            in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
        )
    }
}

ffi_export! { -1;
/// Batch physics & magnetic-attraction step engine for `EntityItem` and `EntityXPOrb`.
/// Exact Y -> X -> Z AABB collision clip, IEEE-754 float-widened drag/gravity/bounce,
/// `EntityXPOrb.supportFriction` `(z - 1)` parity, and resting `OUT_PICKUP_KEEP_SCHEDULED` detection.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_step_pickups_batch(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    attract_ptr: *const f64,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    #[cfg(target_arch = "x86_64")]
    if std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
    {
        return unsafe {
            step_pickups_avx2(
                world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, attract_ptr,
                in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
            )
        };
    }
    unsafe {
        step_pickups_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, attract_ptr,
            in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
        )
    }
}
}

// ---------- Batch Airborne Falling Block (EntityFallingBlock) Kernel ----------

pub const IN_FB_BREAK_ON_LAVA: u32 = 1 << 0;
pub const IN_FB_HAS_VIEWERS: u32 = 1 << 1;

unsafe fn step_falling_blocks_core(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    clipped_out_ptr: *mut f64,
    alive_time_ptr: *const i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
    dim_min_height: i32,
    dim_max_height: i32,
) -> i32 {
    if world.is_null() || first < 0 || n < 0 || world_min_y > world_max_y {
        return -1;
    }
    if n == 0 {
        return 0;
    }
    if pos_ptr.is_null()
        || mot_ptr.is_null()
        || bb_ptr.is_null()
        || y_size_ptr.is_null()
        || clipped_out_ptr.is_null()
        || alive_time_ptr.is_null()
        || in_flags_ptr.is_null()
        || out_flags_ptr.is_null()
    {
        return -1;
    }

    let w = unsafe { &*world };
    let base = first as usize;
    let count = n as usize;
    let pos = unsafe { std::slice::from_raw_parts_mut(pos_ptr.add(base * 3), count * 3) };
    let mot = unsafe { std::slice::from_raw_parts_mut(mot_ptr.add(base * 3), count * 3) };
    let bbs = unsafe { std::slice::from_raw_parts_mut(bb_ptr.add(base * 6), count * 6) };
    let y_sizes = unsafe { std::slice::from_raw_parts_mut(y_size_ptr.add(base), count) };
    let clipped_out = unsafe { std::slice::from_raw_parts_mut(clipped_out_ptr.add(base * 3), count * 3) };
    let alive_times = unsafe { std::slice::from_raw_parts(alive_time_ptr.add(base), count) };
    let in_flags = unsafe { std::slice::from_raw_parts(in_flags_ptr.add(base), count) };
    let out_flags = unsafe { std::slice::from_raw_parts_mut(out_flags_ptr.add(base), count) };

    const GRAV_FB: f64 = 0.04f32 as f64;
    const FRICTION_FB: f64 = (1.0f32 - 0.02f32) as f64;

    let mut sc = ChunkCache::new(w);
    let void_y = world_min_y as f64 - 18.0;
    let mut fast_committed = 0i32;

    for i in 0..count {
        let flags = unsafe { *in_flags.get_unchecked(i) };
        let p3 = i * 3;
        let x0 = unsafe { *pos.get_unchecked(p3) };
        let y0 = unsafe { *pos.get_unchecked(p3 + 1) };
        let z0 = unsafe { *pos.get_unchecked(p3 + 2) };
        if y0 <= void_y || !batch_position_in_bounds(x0, y0, z0) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let b6 = i * 6;
        let bb = [
            unsafe { *bbs.get_unchecked(b6) },
            unsafe { *bbs.get_unchecked(b6 + 1) },
            unsafe { *bbs.get_unchecked(b6 + 2) },
            unsafe { *bbs.get_unchecked(b6 + 3) },
            unsafe { *bbs.get_unchecked(b6 + 4) },
            unsafe { *bbs.get_unchecked(b6 + 5) },
        ];
        if !valid_batch_aabb(&bb) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let mx_in = unsafe { *mot.get_unchecked(p3) };
        let my_in = unsafe { *mot.get_unchecked(p3 + 1) };
        let mz_in = unsafe { *mot.get_unchecked(p3 + 2) };
        if !(mx_in + my_in + mz_in).is_finite()
            || mx_in.abs() > 8.0
            || my_in.abs() > 8.0
            || mz_in.abs() > 8.0
        {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let fx0 = floor_d(x0);
        let fy0 = floor_d(y0);
        let fz0 = floor_d(z0);
        if fy0 < world_min_y || fy0 > world_max_y {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let center_cx = fx0 >> 4;
        let center_cz = fz0 >> 4;
        let Some(center_col) = sc.column(center_cx, center_cz) else {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        };

        // Ensure `Entity.checkBlockCollision()` on `bb` and all cells reachable during `move()` are free
        // of `CELL_SPECIAL_FALLBACK` (portals, fire, lava, water, cobwebs, plates, custom blocks, unloaded).
        let exp_x = 0.5f64.max(mx_in.abs() + 0.3);
        let exp_y = 0.6f64.max((my_in - GRAV_FB).abs() + 0.3);
        let exp_z = 0.5f64.max(mz_in.abs() + 0.3);
        let ibx0 = floor_d(bb[0] - exp_x);
        let raw_iby0 = floor_d(bb[1] - exp_y);
        let raw_iby1 = floor_d(bb[4] + exp_y);
        if floor_d(bb[1] + 0.001) < world_min_y || floor_d(bb[4] - 0.001) > world_max_y {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let iby0 = raw_iby0.max(world_min_y);
        let ibz0 = floor_d(bb[2] - exp_z);
        let ibx1 = floor_d(bb[3] + exp_x);
        let iby1 = raw_iby1.min(world_max_y);
        let ibz1 = floor_d(bb[5] + exp_z);
        let mut env_clean = true;
        if ibx0 <= ibx1 && iby0 <= iby1 && ibz0 <= ibz1 {
            let isy0 = iby0 >> 4;
            let isy1 = iby1 >> 4;
            let same_env_chunk = (ibx0 >> 4) == center_cx
                && (ibx1 >> 4) == center_cx
                && (ibz0 >> 4) == center_cz
                && (ibz1 >> 4) == center_cz;
            'fbenv: for bz in ibz0..=ibz1 {
                let cz = bz >> 4;
                let lz = (bz & 15) as usize;
                for bx in ibx0..=ibx1 {
                    let col = if same_env_chunk {
                        center_col
                    } else {
                        match sc.column(bx >> 4, cz) {
                            Some(c) => c,
                            None => {
                                env_clean = false;
                                break 'fbenv;
                            }
                        }
                    };
                    let col_idx = (((bx & 15) as usize) << 4) | lz;
                    for sy in isy0..=isy1 {
                        let ly0 = if sy == isy0 { iby0 & 15 } else { 0 };
                        let ly1 = if sy == isy1 { iby1 & 15 } else { 15 };
                        let (_dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                        if special != 0 {
                            env_clean = false;
                            break 'fbenv;
                        }
                    }
                }
            }
        }
        if !env_clean {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let mut mx = mx_in;
        let mut my = my_in - GRAV_FB;
        let mut mz = mz_in;
        // Delegate exact zero-motion edge case to Java `isIdleSupportingBelow()`.
        if mx == 0.0 && my == 0.0 && mz == 0.0 {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let ys_in_f32 = unsafe { *y_sizes.get_unchecked(i) } as f32;
        if !ys_in_f32.is_finite() {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let ys_f32 = ((ys_in_f32 as f64) * 0.4f64) as f32;
        let mov_x = mx;
        let mov_y = my;
        let mov_z = mz;
        let Some((cdx, cdy, cdz, clipped_bb)) = clip_aabb_in_mirror(
            &mut sc,
            bb,
            mov_x,
            mov_y,
            mov_z,
            true,
            world_min_y,
            world_max_y,
        ) else {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        };

        let collided_v = mov_y != cdy;
        let collided_h = mov_x != cdx || mov_z != cdz;
        let on_ground = collided_v && mov_y < 0.0;
        // Any landing transition MUST run unmodified in Java before mutating entity fields so all
        // settlement receipts, overlap relocations, snow merges, drops, anvil damage, and events run natively.
        if on_ground {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let x1 = (clipped_bb[0] + clipped_bb[3]) * 0.5;
        let y1 = clipped_bb[1] - (ys_f32 as f64);
        let z1 = (clipped_bb[2] + clipped_bb[5]) * 0.5;
        let fx1 = floor_d(x1);
        let fy1 = floor_d(y1);
        let fz1 = floor_d(z1);
        // Chunk boundary crossing invokes `checkChunks()` mid-move BEFORE post-move friction so new chunk
        // viewers receive pre-friction velocity in `AddEntityPacket`; fall back before mutating Java state.
        if (fx1 >> 4) != center_cx || (fz1 >> 4) != center_cz {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        if mov_x != cdx {
            mx = 0.0;
        }
        if mov_y != cdy {
            my = 0.0;
        }
        if mov_z != cdz {
            mz = 0.0;
        }

        mx *= FRICTION_FB;
        my *= FRICTION_FB;
        mz *= FRICTION_FB;

        let alive_in = unsafe { *alive_times.get_unchecked(i) };
        let Some(next_alive) = alive_in.checked_add(1) else {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        };
        if (next_alive > 100 && (fy1 <= dim_min_height || fy1 > dim_max_height)) || next_alive > 600 {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        if (flags & IN_FB_BREAK_ON_LAVA) != 0 {
            let rx = java_round_f64(x1 - 0.5) as i32;
            let ry = (java_round_f64(y1) as i32).saturating_sub(1);
            let rz = java_round_f64(z1 - 0.5) as i32;
            if ry < world_min_y || ry > world_max_y {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let lc = if (rx >> 4) == center_cx && (rz >> 4) == center_cz {
                center_col.cell((rx & 15) as usize, ry, (rz & 15) as usize)
            } else {
                sc.cell(rx, ry, rz)
            };
            if lc == CELL_SPECIAL_FALLBACK {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
        }

        if my >= 0.0 {
            let by = fy1.saturating_sub(1);
            if by < world_min_y || by > world_max_y {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let bc = center_col.cell((fx1 & 15) as usize, by, (fz1 & 15) as usize);
            if !is_passable_clean(bc) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
        }

        // Entity.updateMovement() clamps strictly `< 0.00001` horizontal motion.
        if mx.abs() < 0.00001 {
            mx = 0.0;
        }
        if mz.abs() < 0.00001 {
            mz = 0.0;
        }

        let pos_changed = x1.to_bits() != x0.to_bits()
            || y1.to_bits() != y0.to_bits()
            || z1.to_bits() != z0.to_bits()
            || clipped_bb != bb;
        if pos_changed {
            pos[p3] = x1;
            pos[p3 + 1] = y1;
            pos[p3 + 2] = z1;
            bbs[b6..b6 + 6].copy_from_slice(&clipped_bb);
        }
        if ys_f32.to_bits() != ys_in_f32.to_bits() {
            y_sizes[i] = ys_f32 as f64;
        }
        clipped_out[p3] = cdx;
        clipped_out[p3 + 1] = cdy;
        clipped_out[p3 + 2] = cdz;

        let mot_changed = mx.to_bits() != mx_in.to_bits()
            || my.to_bits() != my_in.to_bits()
            || mz.to_bits() != mz_in.to_bits();
        if mot_changed {
            mot[p3] = mx;
            mot[p3 + 1] = my;
            mot[p3 + 2] = mz;
        }

        let mut of = OUT_FAST_COMMIT | OUT_IN_TICKING_RANGE | OUT_MOVED;
        if collided_h { of |= OUT_COLLIDED_H; }
        if collided_v { of |= OUT_COLLIDED_V; }
        if pos_changed { of |= OUT_POS_CHANGED; }
        if mot_changed { of |= OUT_MOT_CHANGED; }
        out_flags[i] = of;
        fast_committed += 1;
    }

    fast_committed
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi1,bmi2")]
unsafe fn step_falling_blocks_avx2(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    clipped_out_ptr: *mut f64,
    alive_time_ptr: *const i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
    dim_min_height: i32,
    dim_max_height: i32,
) -> i32 {
    unsafe {
        step_falling_blocks_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, clipped_out_ptr,
            alive_time_ptr, in_flags_ptr, out_flags_ptr,
            world_min_y, world_max_y, dim_min_height, dim_max_height,
        )
    }
}

ffi_export! { -1;
/// Batch airborne physics step engine for `EntityFallingBlock` (sand, gravel, concrete powder, anvils).
/// Landing transitions, chunk crossings, lava breaks, and despawns return `OUT_FALLBACK_JAVA` cleanly
/// BEFORE mutating any output so Java settlement/events execute unchanged.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_step_falling_blocks_batch(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    clipped_out_ptr: *mut f64,
    alive_time_ptr: *const i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
    dim_min_height: i32,
    dim_max_height: i32,
) -> i32 {
    #[cfg(target_arch = "x86_64")]
    if std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
    {
        return unsafe {
            step_falling_blocks_avx2(
                world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, clipped_out_ptr,
                alive_time_ptr, in_flags_ptr, out_flags_ptr,
                world_min_y, world_max_y, dim_min_height, dim_max_height,
            )
        };
    }
    unsafe {
        step_falling_blocks_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, clipped_out_ptr,
            alive_time_ptr, in_flags_ptr, out_flags_ptr,
            world_min_y, world_max_y, dim_min_height, dim_max_height,
        )
    }
}
}

// ---------- 10-Substep Swept AABB Trajectory Pre-Sweep (EntitySlenderProjectile) ----------

const SLENDER_SPLIT_NUMBER: i32 = 10;

fn sweep_slender_projectile_core(
    w: &WorldMirror,
    orig_min_x: f64,
    orig_min_y: f64,
    orig_min_z: f64,
    orig_max_x: f64,
    orig_max_y: f64,
    orig_max_z: f64,
    step_x: f64,
    step_y: f64,
    step_z: f64,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    if !(orig_min_x + orig_min_y + orig_min_z + orig_max_x + orig_max_y + orig_max_z + step_x + step_y + step_z)
        .is_finite()
        || orig_max_x < orig_min_x
        || orig_max_y < orig_min_y
        || orig_max_z < orig_min_z
    {
        return 0;
    }
    let mut sc = ChunkCache::new(w);
    let mut cur_min_x = orig_min_x;
    let mut cur_min_y = orig_min_y;
    let mut cur_min_z = orig_min_z;
    let mut cur_max_x = orig_max_x;
    let mut cur_max_y = orig_max_y;
    let mut cur_max_z = orig_max_z;

    for substep in 0..SLENDER_SPLIT_NUMBER {
        // Exact sequential addition matching `EntitySlenderProjectile.move` lines 137..142.
        let next_min_x = cur_min_x + step_x;
        let next_min_y = cur_min_y + step_y;
        let next_min_z = cur_min_z + step_z;
        let next_max_x = cur_max_x + step_x;
        let next_max_y = cur_max_y + step_y;
        let next_max_z = cur_max_z + step_z;

        let s_min_x = cur_min_x.min(next_min_x);
        let s_min_y = cur_min_y.min(next_min_y);
        let s_min_z = cur_min_z.min(next_min_z);
        let s_max_x = cur_max_x.max(next_max_x);
        let s_max_y = cur_max_y.max(next_max_y);
        let s_max_z = cur_max_z.max(next_max_z);
        if !(s_min_x + s_min_y + s_min_z + s_max_x + s_max_y + s_max_z).is_finite() {
            return substep;
        }

        let min_x = floor_d(s_min_x);
        let min_y = floor_d(s_min_y);
        let min_z = floor_d(s_min_z);
        let max_x = floor_d(s_max_x);
        let max_y = floor_d(s_max_y);
        let max_z = floor_d(s_max_z);

        if min_x <= max_x && min_y <= max_y && min_z <= max_z {
            let clamped_min_y = min_y.max(world_min_y);
            let clamped_max_y = max_y.min(world_max_y);
            if clamped_min_y <= clamped_max_y {
                if check_clip_box_volume(
                    min_x, clamped_min_y, min_z, max_x, clamped_max_y, max_z,
                ).is_none() {
                    return substep;
                }
                let sy0 = clamped_min_y >> 4;
                let sy1 = clamped_max_y >> 4;
                for z in min_z..=max_z {
                    let bzf = z as f64;
                    let z_hit = s_max_z > bzf && s_min_z < bzf + 1.0;
                    let cz = z >> 4;
                    let lz = (z & 15) as usize;
                    for x in min_x..=max_x {
                        let Some(col) = sc.column(x >> 4, cz) else {
                            return substep;
                        };
                        let bxf = x as f64;
                        let xz_hit = z_hit && s_max_x > bxf && s_min_x < bxf + 1.0;
                        let col_idx = (((x & 15) as usize) << 4) | lz;
                        for sy in sy0..=sy1 {
                            let ly0 = if sy == sy0 { clamped_min_y & 15 } else { 0 };
                            let ly1 = if sy == sy1 { clamped_max_y & 15 } else { 15 };
                            let (dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                            if special != 0 {
                                return substep;
                            }
                            if dirty == 0 || !xz_hit {
                                continue;
                            }
                            let mut bits = dirty;
                            let base_y = sy << 4;
                            while bits != 0 {
                                let ly = bits.trailing_zeros() as i32;
                                bits &= bits - 1;
                                let byf = (base_y + ly) as f64;
                                if s_max_y > byf && s_min_y < byf + 1.0 {
                                    return substep;
                                }
                            }
                        }
                    }
                }
            }
        }

        cur_min_x = next_min_x;
        cur_min_y = next_min_y;
        cur_min_z = next_min_z;
        cur_max_x = next_max_x;
        cur_max_y = next_max_y;
        cur_max_z = next_max_z;
    }

    SLENDER_SPLIT_NUMBER
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi1,bmi2")]
unsafe fn sweep_slender_projectile_avx2(
    w: &WorldMirror,
    orig_min_x: f64,
    orig_min_y: f64,
    orig_min_z: f64,
    orig_max_x: f64,
    orig_max_y: f64,
    orig_max_z: f64,
    step_x: f64,
    step_y: f64,
    step_z: f64,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    sweep_slender_projectile_core(
        w, orig_min_x, orig_min_y, orig_min_z, orig_max_x, orig_max_y, orig_max_z,
        step_x, step_y, step_z, world_min_y, world_max_y,
    )
}

ffi_export! { -1;
/// Returns the earliest substep `0..9` whose swept AABB may collide with a block (or touches an
/// unsynced/`CELL_SPECIAL_FALLBACK` cell), or `10` (`SPLIT_NUMBER`) if all 10 substeps are guaranteed
/// free of any colliding block in `CollisionHelper.hasCollisionBlocks(..., checkCanPassThrough=false)`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_sweep_slender_projectile(
    world: *const WorldMirror,
    orig_min_x: f64,
    orig_min_y: f64,
    orig_min_z: f64,
    orig_max_x: f64,
    orig_max_y: f64,
    orig_max_z: f64,
    step_x: f64,
    step_y: f64,
    step_z: f64,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    if world.is_null() || world_min_y > world_max_y {
        return -1;
    }
    let w = unsafe { &*world };
    #[cfg(target_arch = "x86_64")]
    if std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
    {
        return unsafe {
            sweep_slender_projectile_avx2(
                w, orig_min_x, orig_min_y, orig_min_z, orig_max_x, orig_max_y, orig_max_z,
                step_x, step_y, step_z, world_min_y, world_max_y,
            )
        };
    }
    sweep_slender_projectile_core(
        w, orig_min_x, orig_min_y, orig_min_z, orig_max_x, orig_max_y, orig_max_z,
        step_x, step_y, step_z, world_min_y, world_max_y,
    )
}
}

// ---------- Batch Ballistic Projectile (EntityArrow + Thrown Projectiles) Kernel ----------

pub const PROJ_KIND_MASK: u32 = 0xF;
pub const PROJ_KIND_ARROW_AIR: u32 = 0;
pub const PROJ_KIND_ARROW_STUCK: u32 = 1;
pub const PROJ_KIND_SNOWBALL: u32 = 2;
pub const PROJ_KIND_EGG: u32 = 3;
pub const PROJ_KIND_ENDER_PEARL: u32 = 4;
pub const PROJ_KIND_EXP_BOTTLE: u32 = 5;
pub const PROJ_KIND_POTION: u32 = 6;
pub const PROJ_KIND_TRIDENT_AIR: u32 = 7;
pub const PROJ_KIND_TRIDENT_STUCK: u32 = 8;
pub const PROJ_KIND_LLAMA_SPIT: u32 = 9;
pub const PROJ_KIND_WIND_CHARGE: u32 = 10;
pub const PROJ_KIND_GHAST_FIREBALL: u32 = 11;
pub const PROJ_KIND_SMALL_FIREBALL: u32 = 12;
pub const PROJ_KIND_WITHER_SKULL: u32 = 13;

pub const IN_PROJ_HAS_HIT_BLOCK: u32 = 1 << 4;
pub const IN_PROJ_HAS_VIEWERS: u32 = 1 << 5;

pub const OUT_PROJ_ROT_CHANGED: u32 = 1 << 17;
pub const OUT_PROJ_KEEP_SCHEDULED: u32 = 1 << 18;

unsafe fn step_projectiles_core(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    rot_ptr: *mut f64,
    hit_block_ptr: *const i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    if world.is_null() || first < 0 || n < 0 || world_min_y > world_max_y {
        return -1;
    }
    if n == 0 {
        return 0;
    }
    if pos_ptr.is_null()
        || mot_ptr.is_null()
        || bb_ptr.is_null()
        || y_size_ptr.is_null()
        || rot_ptr.is_null()
        || in_flags_ptr.is_null()
        || out_flags_ptr.is_null()
    {
        return -1;
    }

    let w = unsafe { &*world };
    let base = first as usize;
    let count = n as usize;
    let pos = unsafe { std::slice::from_raw_parts_mut(pos_ptr.add(base * 3), count * 3) };
    let mot = unsafe { std::slice::from_raw_parts_mut(mot_ptr.add(base * 3), count * 3) };
    let bbs = unsafe { std::slice::from_raw_parts_mut(bb_ptr.add(base * 6), count * 6) };
    let y_sizes = unsafe { std::slice::from_raw_parts_mut(y_size_ptr.add(base), count) };
    let rots = unsafe { std::slice::from_raw_parts_mut(rot_ptr.add(base * 2), count * 2) };
    let hit_blocks = if hit_block_ptr.is_null() {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(hit_block_ptr.add(base * 3), count * 3) }
    };
    let in_flags = unsafe { std::slice::from_raw_parts(in_flags_ptr.add(base), count) };
    let out_flags = unsafe { std::slice::from_raw_parts_mut(out_flags_ptr.add(base), count) };

    const DRAG_PROJ: f64 = (1.0f32 - 0.01f32) as f64;
    const DRAG_SMALL_FIREBALL: f64 = (1.0f32 - 0.005f32) as f64;
    const GRAV_ARROW: f64 = 0.05f32 as f64;
    const GRAV_SNOW_PEARL: f64 = 0.03f32 as f64;
    const GRAV_EGG: f64 = 0.04f32 as f64;
    const GRAV_EXP_BOTTLE: f64 = 0.1f32 as f64;
    const GRAV_LLAMA_SPIT: f64 = 0.001f32 as f64;

    let mut sc = ChunkCache::new(w);
    let void_y = world_min_y as f64 - 18.0;
    let mut fast_committed = 0i32;

    for i in 0..count {
        let flags = unsafe { *in_flags.get_unchecked(i) };
        let pkind = flags & PROJ_KIND_MASK;
        if pkind > PROJ_KIND_WITHER_SKULL {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let p3 = i * 3;
        let x0 = unsafe { *pos.get_unchecked(p3) };
        let y0 = unsafe { *pos.get_unchecked(p3 + 1) };
        let z0 = unsafe { *pos.get_unchecked(p3 + 2) };
        if y0 <= void_y || !batch_position_in_bounds(x0, y0, z0) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let b6 = i * 6;
        let bb = [
            unsafe { *bbs.get_unchecked(b6) },
            unsafe { *bbs.get_unchecked(b6 + 1) },
            unsafe { *bbs.get_unchecked(b6 + 2) },
            unsafe { *bbs.get_unchecked(b6 + 3) },
            unsafe { *bbs.get_unchecked(b6 + 4) },
            unsafe { *bbs.get_unchecked(b6 + 5) },
        ];
        if !valid_batch_aabb(&bb) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let fx0 = floor_d(x0);
        let fy0 = floor_d(y0);
        let fz0 = floor_d(z0);
        if fy0 < world_min_y || fy0 > world_max_y
            || floor_d(bb[1] + 0.001) < world_min_y
            || floor_d(bb[4] - 0.001) > world_max_y
        {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let center_cx = fx0 >> 4;
        let center_cz = fz0 >> 4;
        let Some(center_col) = sc.column(center_cx, center_cz) else {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        };

        if pkind == PROJ_KIND_ARROW_STUCK || pkind == PROJ_KIND_TRIDENT_STUCK {
            // Verify current AABB neighborhood is free of CELL_SPECIAL_FALLBACK so checkBlockCollision() is a no-op.
            let sbx0 = floor_d(bb[0] - 0.05);
            let sby0 = floor_d(bb[1] - 0.05).max(world_min_y);
            let sbz0 = floor_d(bb[2] - 0.05);
            let sbx1 = floor_d(bb[3] + 0.05);
            let sby1 = floor_d(bb[4] + 0.05).min(world_max_y);
            let sbz1 = floor_d(bb[5] + 0.05);
            let mut stuck_clean = true;
            if sbx0 <= sbx1 && sby0 <= sby1 && sbz0 <= sbz1 {
                let isy0 = sby0 >> 4;
                let isy1 = sby1 >> 4;
                let same_chunk = (sbx0 >> 4) == center_cx
                    && (sbx1 >> 4) == center_cx
                    && (sbz0 >> 4) == center_cz
                    && (sbz1 >> 4) == center_cz;
                'senv: for bz in sbz0..=sbz1 {
                    let cz = bz >> 4;
                    let lz = (bz & 15) as usize;
                    for bx in sbx0..=sbx1 {
                        let col = if same_chunk {
                            center_col
                        } else {
                            match sc.column(bx >> 4, cz) {
                                Some(c) => c,
                                None => {
                                    stuck_clean = false;
                                    break 'senv;
                                }
                            }
                        };
                        let col_idx = (((bx & 15) as usize) << 4) | lz;
                        for sy in isy0..=isy1 {
                            let ly0 = if sy == isy0 { sby0 & 15 } else { 0 };
                            let ly1 = if sy == isy1 { sby1 & 15 } else { 15 };
                            let (_dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                            if special != 0 {
                                stuck_clean = false;
                                break 'senv;
                            }
                        }
                    }
                }
            }
            if !stuck_clean {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            if (flags & IN_PROJ_HAS_HIT_BLOCK) != 0 {
                if hit_blocks.is_empty() {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                let hx = unsafe { *hit_blocks.get_unchecked(p3) };
                let hy = unsafe { *hit_blocks.get_unchecked(p3 + 1) };
                let hz = unsafe { *hit_blocks.get_unchecked(p3 + 2) };
                if hy < world_min_y || hy > world_max_y {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                let hc = if (hx >> 4) == center_cx && (hz >> 4) == center_cz {
                    center_col.cell((hx & 15) as usize, hy, (hz & 15) as usize)
                } else {
                    sc.cell(hx, hy, hz)
                };
                // If lastHitBlock was broken to AIR (or is special/unmirrored), fall back so Java resumes gravity fall!
                if hc == CELL_AIR || hc == CELL_SPECIAL_FALLBACK {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
            }
            // Stuck arrow remains embedded: entityBaseTick(1) returns false (no OUT_PROJ_KEEP_SCHEDULED).
            out_flags[i] = OUT_FAST_COMMIT;
            fast_committed += 1;
            continue;
        }

        // Airborne projectile: center cell must be dry passable (not water or special block).
        if !is_passable_clean(center_col.cell((fx0 & 15) as usize, fy0, (fz0 & 15) as usize)) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let mx_in = unsafe { *mot.get_unchecked(p3) };
        let my_in = unsafe { *mot.get_unchecked(p3 + 1) };
        let mz_in = unsafe { *mot.get_unchecked(p3 + 2) };
        if !(mx_in + my_in + mz_in).is_finite()
            || mx_in.abs() > 8.0
            || my_in.abs() > 8.0
            || mz_in.abs() > 8.0
        {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let (grav, drag) = match pkind {
            PROJ_KIND_ARROW_AIR | PROJ_KIND_POTION | PROJ_KIND_TRIDENT_AIR => (GRAV_ARROW, DRAG_PROJ),
            PROJ_KIND_SNOWBALL | PROJ_KIND_ENDER_PEARL => (GRAV_SNOW_PEARL, DRAG_PROJ),
            PROJ_KIND_EGG => (GRAV_EGG, DRAG_PROJ),
            PROJ_KIND_EXP_BOTTLE => (GRAV_EXP_BOTTLE, DRAG_PROJ),
            PROJ_KIND_LLAMA_SPIT | PROJ_KIND_GHAST_FIREBALL | PROJ_KIND_WITHER_SKULL => (GRAV_LLAMA_SPIT, DRAG_PROJ),
            PROJ_KIND_SMALL_FIREBALL => (GRAV_LLAMA_SPIT, DRAG_SMALL_FIREBALL),
            PROJ_KIND_WIND_CHARGE => (0.0, DRAG_PROJ),
            _ => {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
        };

        // Ensure current AABB + trajectory neighborhood is free of CELL_SPECIAL_FALLBACK (portals, fire, lava,
        // water, cobwebs, pressure plates, tripwires, custom blocks, unloaded sections).
        let exp_x = 0.25f64.max(mx_in.abs() + 0.15);
        let exp_y = 0.25f64.max((my_in - grav).abs() + 0.15);
        let exp_z = 0.25f64.max(mz_in.abs() + 0.15);
        let ibx0 = floor_d(bb[0] - exp_x);
        let iby0 = floor_d(bb[1] - exp_y).max(world_min_y);
        let ibz0 = floor_d(bb[2] - exp_z);
        let ibx1 = floor_d(bb[3] + exp_x);
        let iby1 = floor_d(bb[4] + exp_y).min(world_max_y);
        let ibz1 = floor_d(bb[5] + exp_z);
        let mut env_clean = true;
        if ibx0 <= ibx1 && iby0 <= iby1 && ibz0 <= ibz1 {
            let isy0 = iby0 >> 4;
            let isy1 = iby1 >> 4;
            let same_env_chunk = (ibx0 >> 4) == center_cx
                && (ibx1 >> 4) == center_cx
                && (ibz0 >> 4) == center_cz
                && (ibz1 >> 4) == center_cz;
            'prenv: for bz in ibz0..=ibz1 {
                let cz = bz >> 4;
                let lz = (bz & 15) as usize;
                for bx in ibx0..=ibx1 {
                    let col = if same_env_chunk {
                        center_col
                    } else {
                        match sc.column(bx >> 4, cz) {
                            Some(c) => c,
                            None => {
                                env_clean = false;
                                break 'prenv;
                            }
                        }
                    };
                    let col_idx = (((bx & 15) as usize) << 4) | lz;
                    for sy in isy0..=isy1 {
                        let ly0 = if sy == isy0 { iby0 & 15 } else { 0 };
                        let ly1 = if sy == isy1 { iby1 & 15 } else { 15 };
                        let (_dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                        if special != 0 {
                            env_clean = false;
                            break 'prenv;
                        }
                    }
                }
            }
        }
        if !env_clean {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        // Exact EntityProjectile.updateMotion() (note: drag applies only to X and Z, NOT Y!).
        let my = my_in - grav;
        let mx = mx_in * drag;
        let mz = mz_in * drag;
        if mx == 0.0 && my == 0.0 && mz == 0.0 {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let ys_in_f32 = unsafe { *y_sizes.get_unchecked(i) } as f32;
        if !ys_in_f32.is_finite() {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let ys_f32 = ((ys_in_f32 as f64) * 0.4f64) as f32;

        let new_bb = if pkind == PROJ_KIND_ARROW_AIR || pkind == PROJ_KIND_TRIDENT_AIR {
            let step_x = mx / (SLENDER_SPLIT_NUMBER as f64);
            let step_y = my / (SLENDER_SPLIT_NUMBER as f64);
            let step_z = mz / (SLENDER_SPLIT_NUMBER as f64);
            if sweep_slender_projectile_core(
                w, bb[0], bb[1], bb[2], bb[3], bb[4], bb[5],
                step_x, step_y, step_z, world_min_y, world_max_y,
            ) < SLENDER_SPLIT_NUMBER
            {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            [
                bb[0] + mx,
                bb[1] + my,
                bb[2] + mz,
                bb[3] + mx,
                bb[4] + my,
                bb[5] + mz,
            ]
        } else {
            let Some((cdx, cdy, cdz, clipped_bb)) = clip_aabb_in_mirror(
                &mut sc,
                bb,
                mx,
                my,
                mz,
                true,
                world_min_y,
                world_max_y,
            ) else {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            };
            // Any block collision must run in Java pre-mutation so ProjectileHitEvent / teleport / XP / particles fire.
            if cdx != mx || cdy != my || cdz != mz {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            clipped_bb
        };

        let x1 = (new_bb[0] + new_bb[3]) / 2.0;
        let y1 = new_bb[1] - (ys_f32 as f64);
        let z1 = (new_bb[2] + new_bb[5]) / 2.0;
        if (floor_d(x1) >> 4) != center_cx || (floor_d(z1) >> 4) != center_cz {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        // Exact EntityProjectile.updateRotation() BEFORE Java Entity.updateMovement()'s `< 0.00001` clamp
        // (leaving pre-clamp motion in `mot` so Java `commitProjectile` records exact `clippedDX/DY/DZ` before clamping).
        let f = ((mx * mx) + (mz * mz)).sqrt();
        let yaw1 = (fastmath_atan2(mx, mz) * 180.0) / std::f64::consts::PI;
        let pitch1 = (fastmath_atan2(my, f) * 180.0) / std::f64::consts::PI;
        if !(yaw1 + pitch1).is_finite() {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let r2 = i * 2;
        let yaw0 = unsafe { *rots.get_unchecked(r2) };
        let pitch0 = unsafe { *rots.get_unchecked(r2 + 1) };

        let pos_changed = x1.to_bits() != x0.to_bits()
            || y1.to_bits() != y0.to_bits()
            || z1.to_bits() != z0.to_bits()
            || new_bb != bb;
        if pos_changed {
            pos[p3] = x1;
            pos[p3 + 1] = y1;
            pos[p3 + 2] = z1;
            bbs[b6..b6 + 6].copy_from_slice(&new_bb);
        }
        if ys_f32.to_bits() != ys_in_f32.to_bits() {
            y_sizes[i] = ys_f32 as f64;
        }
        let mot_changed = mx.to_bits() != mx_in.to_bits()
            || my.to_bits() != my_in.to_bits()
            || mz.to_bits() != mz_in.to_bits();
        if mot_changed {
            mot[p3] = mx;
            mot[p3 + 1] = my;
            mot[p3 + 2] = mz;
        }
        let rot_changed = yaw1.to_bits() != yaw0.to_bits() || pitch1.to_bits() != pitch0.to_bits();
        if rot_changed {
            rots[r2] = yaw1;
            rots[r2 + 1] = pitch1;
        }

        let mut of = OUT_FAST_COMMIT | OUT_IN_TICKING_RANGE | OUT_MOVED | OUT_PROJ_KEEP_SCHEDULED;
        if pos_changed { of |= OUT_POS_CHANGED; }
        if mot_changed { of |= OUT_MOT_CHANGED; }
        if rot_changed { of |= OUT_PROJ_ROT_CHANGED; }
        out_flags[i] = of;
        fast_committed += 1;
    }

    fast_committed
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi1,bmi2")]
unsafe fn step_projectiles_avx2(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    rot_ptr: *mut f64,
    hit_block_ptr: *const i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    unsafe {
        step_projectiles_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, rot_ptr,
            hit_block_ptr, in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
        )
    }
}

ffi_export! { -1;
/// Batch physics, 10-substep slender sweep / AABB clip, `FastMath.atan2` rotation, and stuck-arrow/trident
/// wall-integrity check for `EntityArrow`, `EntityThrownTrident`, `EntitySnowball`, `EntityEgg`, `EntityEnderPearl`,
/// `EntityExpBottle`, `EntityPotion`, and `EntityLlamaSpit`.
/// Any block impact, liquid contact, chunk boundary crossing, or broken stuck block returns `OUT_FALLBACK_JAVA`
/// pre-mutation so Java events and side effects execute unchanged.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_step_projectiles_batch(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    rot_ptr: *mut f64,
    hit_block_ptr: *const i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    #[cfg(target_arch = "x86_64")]
    if std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
    {
        return unsafe {
            step_projectiles_avx2(
                world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, rot_ptr,
                hit_block_ptr, in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
            )
        };
    }
        unsafe {
            step_projectiles_core(
                world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr, rot_ptr,
                hit_block_ptr, in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
            )
        }
    }
}

// ---------- Batch Primed TNT (EntityPrimedTNT) Kernel ----------

pub const IN_TNT_ON_GROUND: u32 = 1 << 0;
pub const IN_TNT_HAS_VIEWERS: u32 = 1 << 1;

unsafe fn step_tnt_core(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    clipped_out_ptr: *mut f64,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    if world.is_null() || first < 0 || n < 0 || world_min_y > world_max_y {
        return -1;
    }
    if n == 0 {
        return 0;
    }
    if pos_ptr.is_null()
        || mot_ptr.is_null()
        || bb_ptr.is_null()
        || y_size_ptr.is_null()
        || clipped_out_ptr.is_null()
        || in_flags_ptr.is_null()
        || out_flags_ptr.is_null()
    {
        return -1;
    }

    let w = unsafe { &*world };
    let base = first as usize;
    let count = n as usize;
    let pos = unsafe { std::slice::from_raw_parts_mut(pos_ptr.add(base * 3), count * 3) };
    let mot = unsafe { std::slice::from_raw_parts_mut(mot_ptr.add(base * 3), count * 3) };
    let bbs = unsafe { std::slice::from_raw_parts_mut(bb_ptr.add(base * 6), count * 6) };
    let y_sizes = unsafe { std::slice::from_raw_parts_mut(y_size_ptr.add(base), count) };
    let clipped_out = unsafe { std::slice::from_raw_parts_mut(clipped_out_ptr.add(base * 3), count * 3) };
    let in_flags = unsafe { std::slice::from_raw_parts(in_flags_ptr.add(base), count) };
    let out_flags = unsafe { std::slice::from_raw_parts_mut(out_flags_ptr.add(base), count) };

    const GRAV_TNT: f64 = 0.04f32 as f64;
    const FRICTION_TNT: f64 = (1.0f32 - 0.02f32) as f64;

    let mut sc = ChunkCache::new(w);
    let void_y = world_min_y as f64 - 18.0;
    let mut fast_committed = 0i32;

    for i in 0..count {
        let flags = unsafe { *in_flags.get_unchecked(i) };
        let was_on_ground = (flags & IN_TNT_ON_GROUND) != 0;
        let p3 = i * 3;
        let x0 = unsafe { *pos.get_unchecked(p3) };
        let y0 = unsafe { *pos.get_unchecked(p3 + 1) };
        let z0 = unsafe { *pos.get_unchecked(p3 + 2) };
        if y0 <= void_y || !batch_position_in_bounds(x0, y0, z0) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let b6 = i * 6;
        let bb = [
            unsafe { *bbs.get_unchecked(b6) },
            unsafe { *bbs.get_unchecked(b6 + 1) },
            unsafe { *bbs.get_unchecked(b6 + 2) },
            unsafe { *bbs.get_unchecked(b6 + 3) },
            unsafe { *bbs.get_unchecked(b6 + 4) },
            unsafe { *bbs.get_unchecked(b6 + 5) },
        ];
        if !valid_batch_aabb(&bb) {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let mx_in = unsafe { *mot.get_unchecked(p3) };
        let my_in = unsafe { *mot.get_unchecked(p3 + 1) };
        let mz_in = unsafe { *mot.get_unchecked(p3 + 2) };
        if !(mx_in + my_in + mz_in).is_finite()
            || mx_in.abs() > 8.0
            || my_in.abs() > 8.0
            || mz_in.abs() > 8.0
        {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let fx0 = floor_d(x0);
        let fy0 = floor_d(y0);
        let fz0 = floor_d(z0);
        if fy0 < world_min_y
            || fy0 > world_max_y
            || floor_d(bb[1] + 0.001) < world_min_y
            || floor_d(bb[4] - 0.001) > world_max_y
        {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }
        let center_cx = fx0 >> 4;
        let center_cz = fz0 >> 4;
        let Some(center_col) = sc.column(center_cx, center_cz) else {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        };

        let mut mx = mx_in;
        let mut my = if !was_on_ground { my_in - GRAV_TNT } else { my_in };
        let mut mz = mz_in;

        // Ensure current AABB + trajectory neighborhood is free of CELL_SPECIAL_FALLBACK (portals, fire, lava,
        // water, cobwebs, pressure plates, tripwires, slime/bed blocks, custom blocks, unloaded sections).
        let exp_x = 0.5f64.max(mx.abs() + 0.3);
        let exp_y = 0.6f64.max(my.abs() + 0.3);
        let exp_z = 0.5f64.max(mz.abs() + 0.3);
        let ibx0 = floor_d(bb[0] - exp_x);
        let iby0 = floor_d(bb[1] - exp_y).max(world_min_y);
        let ibz0 = floor_d(bb[2] - exp_z);
        let ibx1 = floor_d(bb[3] + exp_x);
        let iby1 = floor_d(bb[4] + exp_y).min(world_max_y);
        let ibz1 = floor_d(bb[5] + exp_z);
        let mut env_clean = true;
        if ibx0 <= ibx1 && iby0 <= iby1 && ibz0 <= ibz1 {
            let isy0 = iby0 >> 4;
            let isy1 = iby1 >> 4;
            let same_env_chunk = (ibx0 >> 4) == center_cx
                && (ibx1 >> 4) == center_cx
                && (ibz0 >> 4) == center_cz
                && (ibz1 >> 4) == center_cz;
            'tntenv: for bz in ibz0..=ibz1 {
                let cz = bz >> 4;
                let lz = (bz & 15) as usize;
                for bx in ibx0..=ibx1 {
                    let col = if same_env_chunk {
                        center_col
                    } else {
                        match sc.column(bx >> 4, cz) {
                            Some(c) => c,
                            None => {
                                env_clean = false;
                                break 'tntenv;
                            }
                        }
                    };
                    let col_idx = (((bx & 15) as usize) << 4) | lz;
                    for sy in isy0..=isy1 {
                        let ly0 = if sy == isy0 { iby0 & 15 } else { 0 };
                        let ly1 = if sy == isy1 { iby1 & 15 } else { 15 };
                        let (_dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                        if special != 0 {
                            env_clean = false;
                            break 'tntenv;
                        }
                    }
                }
            }
        }
        if !env_clean {
            out_flags[i] = OUT_FALLBACK_JAVA;
            continue;
        }

        let mut x1 = x0;
        let mut y1 = y0;
        let mut z1 = z0;
        let mut new_bb = bb;
        let mut collided_h = false;
        let mut collided_v = false;
        let on_ground: bool;
        let moved: bool;

        if mx == 0.0 && my == 0.0 && mz == 0.0 {
            // Exact Entity.move(0, ±0.0, 0) -> `this.onGround = this.isIdleSupportingBelow(); return false;`
            let by = floor_d(y0 - 1.0);
            if by < world_min_y || by > world_max_y {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let bc = center_col.cell((fx0 & 15) as usize, by, (fz0 & 15) as usize);
            if bc == CELL_SPECIAL_FALLBACK {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            on_ground = is_solid_full(bc);
            moved = false;
        } else {
            let ys_in_f32 = unsafe { *y_sizes.get_unchecked(i) } as f32;
            if !ys_in_f32.is_finite() {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let ys_f32 = ((ys_in_f32 as f64) * 0.4f64) as f32;
            let mov_x = mx;
            let mov_y = my;
            let mov_z = mz;
            let Some((cdx, cdy, cdz, clipped_bb)) = clip_aabb_in_mirror(
                &mut sc,
                bb,
                mov_x,
                mov_y,
                mov_z,
                true,
                world_min_y,
                world_max_y,
            ) else {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            };

            x1 = (clipped_bb[0] + clipped_bb[3]) * 0.5;
            y1 = clipped_bb[1] - (ys_f32 as f64);
            z1 = (clipped_bb[2] + clipped_bb[5]) * 0.5;
            // Chunk boundary crossing invokes `checkChunks()` mid-move BEFORE post-move friction so new chunk
            // viewers receive pre-friction velocity in `AddEntityPacket`; fall back pre-mutation.
            if (floor_d(x1) >> 4) != center_cx || (floor_d(z1) >> 4) != center_cz {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            new_bb = clipped_bb;
            moved = true;
            collided_v = mov_y != cdy;
            collided_h = mov_x != cdx || mov_z != cdz;
            on_ground = collided_v && mov_y < 0.0;
            if mov_x != cdx {
                mx = 0.0;
            }
            if mov_y != cdy {
                my = 0.0;
            }
            if mov_z != cdz {
                mz = 0.0;
            }
            if ys_f32.to_bits() != ys_in_f32.to_bits() {
                y_sizes[i] = ys_f32 as f64;
            }
            clipped_out[p3] = cdx;
            clipped_out[p3 + 1] = cdy;
            clipped_out[p3 + 2] = cdz;
        }

        // Pre-updateMovement air drag (`float friction = 1 - 0.02f`); Java `commitPrimedTnt` then runs
        // `updateMovement()` (`|mx/mz| < 0.00001 -> 0.0` + viewer sync) BEFORE `if (onGround) { my *= -0.5; mx *= 0.7; mz *= 0.7; }`.
        mx *= FRICTION_TNT;
        my *= FRICTION_TNT;
        mz *= FRICTION_TNT;

        let pos_changed = moved
            && (x1.to_bits() != x0.to_bits()
                || y1.to_bits() != y0.to_bits()
                || z1.to_bits() != z0.to_bits()
                || new_bb != bb);
        if pos_changed {
            pos[p3] = x1;
            pos[p3 + 1] = y1;
            pos[p3 + 2] = z1;
            bbs[b6..b6 + 6].copy_from_slice(&new_bb);
        }
        let mot_changed = mx.to_bits() != mx_in.to_bits()
            || my.to_bits() != my_in.to_bits()
            || mz.to_bits() != mz_in.to_bits();
        if mot_changed {
            mot[p3] = mx;
            mot[p3 + 1] = my;
            mot[p3 + 2] = mz;
        }

        let mut of = OUT_FAST_COMMIT | OUT_IN_TICKING_RANGE;
        if on_ground { of |= OUT_ON_GROUND; }
        if collided_h { of |= OUT_COLLIDED_H; }
        if collided_v { of |= OUT_COLLIDED_V; }
        if moved { of |= OUT_MOVED; }
        if pos_changed { of |= OUT_POS_CHANGED; }
        if mot_changed { of |= OUT_MOT_CHANGED; }
        out_flags[i] = of;
        fast_committed += 1;
    }

    fast_committed
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi1,bmi2")]
unsafe fn step_tnt_avx2(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    clipped_out_ptr: *mut f64,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    unsafe {
        step_tnt_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr,
            clipped_out_ptr, in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
        )
    }
}

ffi_export! { -1;
/// Batch physics, Y -> X -> Z AABB collision clip, idle support probe, and pre-bounce air drag
/// for `EntityPrimedTNT` (`0.98 x 0.98`, `gravity = 0.04f`, `drag = 0.02f`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_step_tnt_batch(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    y_size_ptr: *mut f64,
    clipped_out_ptr: *mut f64,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    world_min_y: i32,
    world_max_y: i32,
) -> i32 {
    #[cfg(target_arch = "x86_64")]
    if std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
    {
        return unsafe {
            step_tnt_avx2(
                world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr,
                clipped_out_ptr, in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
            )
        };
    }
    unsafe {
        step_tnt_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, y_size_ptr,
            clipped_out_ptr, in_flags_ptr, out_flags_ptr, world_min_y, world_max_y,
        )
    }
}
}

// ---------- 6th Lane: Batch Jumper (EntitySlime, EntityMagmaCube, EntityRabbit, EntityFrog) Kernel ----------

#[derive(Clone, Copy)]
struct JumperArchetype {
    speed: f64,
    stop_sq: f64,
    eye_height: f64,
    is_hostile: bool,
}

pub const JUMP_ARCH_SLIME_S1: usize = 0;
pub const JUMP_ARCH_SLIME_S2: usize = 1;
pub const JUMP_ARCH_SLIME_S4: usize = 2;
pub const JUMP_ARCH_MAGMA_S1: usize = 3;
pub const JUMP_ARCH_MAGMA_S2: usize = 4;
pub const JUMP_ARCH_MAGMA_S3: usize = 5;
pub const JUMP_ARCH_RABBIT_ADULT: usize = 6;
pub const JUMP_ARCH_RABBIT_BABY: usize = 7;
pub const JUMP_ARCH_FROG_ADULT: usize = 8;
pub const JUMP_ARCH_FROG_BABY: usize = 9;

const JUMPER_ARCHETYPES: [JumperArchetype; 10] = [
    // 0..2: EntitySlime size 1, 2, 4 (w = h = 0.51f + size * 0.51f, speed = 1.0)
    JumperArchetype { speed: 1.0, stop_sq: java_jump_stop_sq(0.51f32 + 1.0f32 * 0.51f32), eye_height: java_eye_height(0.51f32 + 1.0f32 * 0.51f32), is_hostile: true },
    JumperArchetype { speed: 1.0, stop_sq: java_jump_stop_sq(0.51f32 + 2.0f32 * 0.51f32), eye_height: java_eye_height(0.51f32 + 2.0f32 * 0.51f32), is_hostile: true },
    JumperArchetype { speed: 1.0, stop_sq: java_jump_stop_sq(0.51f32 + 4.0f32 * 0.51f32), eye_height: java_eye_height(0.51f32 + 4.0f32 * 0.51f32), is_hostile: true },
    // 3..5: EntityMagmaCube size 1, 2, 3 (w = h = 0.51f + size * 0.51f, speed = 1.0, noFallDamage)
    JumperArchetype { speed: 1.0, stop_sq: java_jump_stop_sq(0.51f32 + 1.0f32 * 0.51f32), eye_height: java_eye_height(0.51f32 + 1.0f32 * 0.51f32), is_hostile: true },
    JumperArchetype { speed: 1.0, stop_sq: java_jump_stop_sq(0.51f32 + 2.0f32 * 0.51f32), eye_height: java_eye_height(0.51f32 + 2.0f32 * 0.51f32), is_hostile: true },
    JumperArchetype { speed: 1.0, stop_sq: java_jump_stop_sq(0.51f32 + 3.0f32 * 0.51f32), eye_height: java_eye_height(0.51f32 + 3.0f32 * 0.51f32), is_hostile: true },
    // 6..7: EntityRabbit adult (0.402) & baby (0.268), speed = 1.2
    JumperArchetype { speed: 1.2, stop_sq: java_jump_stop_sq(0.402f32), eye_height: java_eye_height(0.402f32), is_hostile: false },
    JumperArchetype { speed: 1.2, stop_sq: java_jump_stop_sq(0.268f32), eye_height: java_eye_height(0.268f32), is_hostile: false },
    // 8..9: EntityFrog adult (speed = 1.0) & baby (speed = 1.2), unbranched w = 0.5, h = 0.55
    JumperArchetype { speed: 1.0, stop_sq: java_jump_stop_sq(0.5f32), eye_height: java_eye_height(0.55f32), is_hostile: false },
    JumperArchetype { speed: 1.2, stop_sq: java_jump_stop_sq(0.5f32), eye_height: java_eye_height(0.55f32), is_hostile: false },
];

unsafe fn step_jumpers_core(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    target_ptr: *mut f64,
    follow_pos_ptr: *const f64,
    yaw_ptr: *mut f64,
    stay_move_ptr: *mut i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    players_ptr: *const f64,
    player_flags_ptr: *const u32,
    n_players: i32,
    players_epoch: u64,
    activation_range_sq: f64,
    world_min_y: i32,
    world_max_y: i32,
    tick_rng_seed: u64,
) -> i32 {
    if world.is_null()
        || n < 0
        || first < 0
        || n_players < 0
        || (n > 0
            && (pos_ptr.is_null()
                || mot_ptr.is_null()
                || bb_ptr.is_null()
                || target_ptr.is_null()
                || yaw_ptr.is_null()
                || stay_move_ptr.is_null()
                || in_flags_ptr.is_null()
                || out_flags_ptr.is_null()))
        || (n_players > 0 && (players_ptr.is_null() || player_flags_ptr.is_null()))
    {
        return -1;
    }
    let count = n as usize;
    if count == 0 {
        return 0;
    }
    let f = first as usize;
    let (
        pos_ptr,
        mot_ptr,
        bb_ptr,
        target_ptr,
        follow_pos_ptr,
        yaw_ptr,
        stay_move_ptr,
        in_flags_ptr,
        out_flags_ptr,
    ) = unsafe {
        (
            pos_ptr.add(f * 3),
            mot_ptr.add(f * 3),
            bb_ptr.add(f * 6),
            target_ptr.add(f * 3),
            if follow_pos_ptr.is_null() { std::ptr::null() } else { follow_pos_ptr.add(f * 3) },
            yaw_ptr.add(f),
            stay_move_ptr.add(f * 2),
            in_flags_ptr.add(f),
            out_flags_ptr.add(f),
        )
    };

    let w = unsafe { &*world };
    let pos = unsafe { std::slice::from_raw_parts_mut(pos_ptr, count * 3) };
    let mot = unsafe { std::slice::from_raw_parts_mut(mot_ptr, count * 3) };
    let bbs = unsafe { std::slice::from_raw_parts_mut(bb_ptr, count * 6) };
    let targets = unsafe { std::slice::from_raw_parts_mut(target_ptr, count * 3) };
    let follow_pos = if follow_pos_ptr.is_null() {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(follow_pos_ptr, count * 3) }
    };
    let yaws = unsafe { std::slice::from_raw_parts_mut(yaw_ptr, count) };
    let stay_move = unsafe { std::slice::from_raw_parts_mut(stay_move_ptr, count * 2) };
    let in_flags = unsafe { std::slice::from_raw_parts(in_flags_ptr, count) };
    let out_flags = unsafe { std::slice::from_raw_parts_mut(out_flags_ptr, count) };
    let np = n_players as usize;
    let players = if np == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(players_ptr, np * 3) }
    };
    let pflags = if np == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(player_flags_ptr, np) }
    };

    const GRAV_F64: f64 = 0.08f32 as f64;
    const GRAV_X2: f64 = (0.08f32 * 2.0f32) as f64;
    const GRAV_X5: f64 = (0.08f32 * 5.0f32) as f64;
    const GRAV_QTR: f64 = (0.08f32 as f64) * 0.25f64;
    const NEG_GRAV_X4: f64 = (-0.08f32 * 4.0f32) as f64;

    PLAYER_SCAN_BUF.with(|pbuf_cell| {
        let mut pbuf = pbuf_cell.borrow_mut();
        pbuf.load_if_stale(w.world_id, players_epoch, players, pflags, np);

        let activation_range = activation_range_sq.sqrt() * (1.0 + 1e-9) + 1e-6;
        let mut last_hit_p = 0usize;
        let mut sc = ChunkCache::new(w);
        let void_y = world_min_y as f64 - 18.0;
        let mut fast_committed = 0i32;

        for i in 0..count {
            let flags = unsafe { *in_flags.get_unchecked(i) };
            let p3 = i * 3;
            let x0 = unsafe { *pos.get_unchecked(p3) };
            let y0 = unsafe { *pos.get_unchecked(p3 + 1) };
            let z0 = unsafe { *pos.get_unchecked(p3 + 2) };
            if y0 <= void_y || !batch_position_in_bounds(x0, y0, z0) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let arch_idx = ((flags >> ARCH_SHIFT) & ARCH_MASK) as usize;
            if arch_idx >= JUMPER_ARCHETYPES.len() {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let arch = unsafe { *JUMPER_ARCHETYPES.get_unchecked(arch_idx) };

            let in_range = pbuf.any_in_activation(x0, z0, activation_range_sq, activation_range, &mut last_hit_p);
            let check_target_search = (flags & IN_NEEDS_TARGET_SEARCH) != 0;
            if check_target_search && in_range {
                if (flags & IN_TARGETS_ONLY_PLAYERS) == 0
                    || pbuf.any_target_near(x0, y0, z0, (flags & IN_IS_HOSTILE_MOB) != 0)
                {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
            }

            let bb_base = i * 6;
            let bb = [
                unsafe { *bbs.get_unchecked(bb_base) },
                unsafe { *bbs.get_unchecked(bb_base + 1) },
                unsafe { *bbs.get_unchecked(bb_base + 2) },
                unsafe { *bbs.get_unchecked(bb_base + 3) },
                unsafe { *bbs.get_unchecked(bb_base + 4) },
                unsafe { *bbs.get_unchecked(bb_base + 5) },
            ];
            if !valid_batch_aabb(&bb) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            let fx = floor_d(x0);
            let fy = floor_d(y0);
            let fz = floor_d(z0);
            let center_cx = fx >> 4;
            let center_cz = fz >> 4;
            let Some(center_col) = sc.column(center_cx, center_cz) else {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            };
            let flx = (fx & 15) as usize;
            let flz = (fz & 15) as usize;

            let eye_c = center_col.cell(flx, floor_d(y0 + arch.eye_height), flz);
            if !is_passable_clean(eye_c) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            let ibx0 = floor_d(bb[0]);
            let iby0 = floor_d(bb[1]).max(world_min_y);
            let ibz0 = floor_d(bb[2]);
            let ibx1 = floor_d(bb[3]);
            let iby1 = floor_d(bb[4]).min(world_max_y);
            let ibz1 = floor_d(bb[5]);
            let mut env_clean = true;
            let same_env_chunk = (ibx0 >> 4) == center_cx
                && (ibx1 >> 4) == center_cx
                && (ibz0 >> 4) == center_cz
                && (ibz1 >> 4) == center_cz;
            if ibx0 <= ibx1 && iby0 <= iby1 && ibz0 <= ibz1
                && !(same_env_chunk && center_col.small_box_is_clean(ibx0, iby0, ibz0, ibx1, iby1, ibz1))
            {
                let isy0 = iby0 >> 4;
                let isy1 = iby1 >> 4;
                'jenv: for bz in ibz0..=ibz1 {
                    let bzf = bz as f64;
                    let z_in = bb[5] > bzf && bb[2] < bzf + 1.0;
                    let cz = bz >> 4;
                    let lz = (bz & 15) as usize;
                    for bx in ibx0..=ibx1 {
                        let bxf = bx as f64;
                        let xz_in = z_in && bb[3] > bxf && bb[0] < bxf + 1.0;
                        let col = if same_env_chunk {
                            center_col
                        } else {
                            match sc.column(bx >> 4, cz) {
                                Some(c) => c,
                                None => {
                                    env_clean = false;
                                    break 'jenv;
                                }
                            }
                        };
                        let col_idx = (((bx & 15) as usize) << 4) | lz;
                        for sy in isy0..=isy1 {
                            let ly0 = if sy == isy0 { iby0 & 15 } else { 0 };
                            let ly1 = if sy == isy1 { iby1 & 15 } else { 15 };
                            let (dirty, special) = col.section_col_masks(sy, col_idx, y_range_mask(ly0, ly1));
                            if special != 0 {
                                env_clean = false;
                                break 'jenv;
                            }
                            if dirty == 0 || !xz_in {
                                continue;
                            }
                            let mut bits = dirty;
                            let base_y = sy << 4;
                            while bits != 0 {
                                let ly = bits.trailing_zeros() as i32;
                                bits &= bits - 1;
                                let byf = (base_y + ly) as f64;
                                if bb[4] > byf && bb[1] < byf + 1.0 {
                                    env_clean = false;
                                    break 'jenv;
                                }
                            }
                        }
                    }
                }
            }
            if !env_clean {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            let feet_c = center_col.cell(flx, fy, flz);
            let down_c = center_col.cell(flx, fy - 1, flz);
            if !is_passable_clean(feet_c)
                || (down_c != CELL_AIR && !is_solid_full(down_c) && down_c != CELL_PASSABLE_DRY)
            {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }

            // BaseEntity.entityBaseTick moveTime decrement
            let sm2 = i * 2;
            let stay_time_in = unsafe { *stay_move.get_unchecked(sm2) };
            let move_time_in = unsafe { *stay_move.get_unchecked(sm2 + 1) };
            let mut stay_time = stay_time_in;
            let mut move_time = move_time_in;
            if move_time > 0 {
                move_time -= 1;
            }

            if !in_range {
                let mut of = OUT_FAST_COMMIT
                    | if (flags & IN_ON_GROUND) != 0 {
                        OUT_ON_GROUND
                    } else {
                        0
                    };
                if move_time != move_time_in {
                    stay_move[sm2 + 1] = move_time;
                    of |= OUT_STAY_MOVE_CHANGED;
                }
                out_flags[i] = of;
                fast_committed += 1;
                continue;
            }

            // Note: unlike EntityWalking, EntityJumping does NOT clear `onGround` when `down_c == CELL_AIR`.
            let mut on_ground = (flags & IN_ON_GROUND) != 0;
            let mx_in = unsafe { *mot.get_unchecked(p3) };
            let my_in = unsafe { *mot.get_unchecked(p3 + 1) };
            let mz_in = unsafe { *mot.get_unchecked(p3 + 2) };
            let mut mx = mx_in;
            let mut my = my_in;
            let mut mz = mz_in;
            let cur_yaw_in = unsafe { *yaws.get_unchecked(i) };
            let mut cur_yaw = cur_yaw_in;
            let mut yaw_changed = false;
            let mut target_changed = false;

            let has_follow = (flags & IN_HAS_FOLLOW_TARGET) != 0;
            if has_follow && follow_pos.is_empty() {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            let mut has_target = (flags & IN_HAS_TARGET) != 0;
            let (mut tx, mut ty, mut tz) = if has_target {
                (
                    unsafe { *targets.get_unchecked(p3) },
                    unsafe { *targets.get_unchecked(p3 + 1) },
                    unsafe { *targets.get_unchecked(p3 + 2) },
                )
            } else {
                (0.0, 0.0, 0.0)
            };
            let (fx_t, fy_t, fz_t) = if has_follow {
                (
                    unsafe { *follow_pos.get_unchecked(p3) },
                    unsafe { *follow_pos.get_unchecked(p3 + 1) },
                    unsafe { *follow_pos.get_unchecked(p3 + 2) },
                )
            } else {
                (0.0, 0.0, 0.0)
            };

            if (flags & IN_MOB_AI_ENABLED) != 0 {
                if has_follow {
                    if !(fx_t + fy_t + fz_t).is_finite() {
                        out_flags[i] = OUT_FALLBACK_JAVA;
                        continue;
                    }
                    let fdx = fx_t - x0;
                    let fdy = fy_t - y0;
                    let fdz = fz_t - z0;
                    let follow_dist_sq = fdx * fdx + fdy * fdy + fdz * fdz;
                    if arch.is_hostile && follow_dist_sq <= 2.25 {
                        out_flags[i] = OUT_FALLBACK_JAVA;
                        continue;
                    }
                    let diff = fdx.abs() + fdz.abs();
                    if diff == 0.0 || stay_time > 0 || follow_dist_sq <= arch.stop_sq {
                        mx = 0.0;
                        mz = 0.0;
                    } else {
                        mx = arch.speed * 0.15 * (fdx / diff);
                        mz = arch.speed * 0.15 * (fdz / diff);
                    }
                    if stay_time <= 0 && diff != 0.0 {
                        if (flags & IN_CAN_ROTATE) == 0 {
                            out_flags[i] = OUT_FALLBACK_JAVA;
                            continue;
                        }
                        let target_yaw = fastmath_to_degrees(-fastmath_atan2(fdx / diff, fdz / diff));
                        let Some(next_yaw) = clamp_yaw_step(cur_yaw, target_yaw) else {
                            out_flags[i] = OUT_FALLBACK_JAVA;
                            continue;
                        };
                        cur_yaw = next_yaw;
                        yaw_changed = true;
                    }
                } else if (flags & IN_LOOKUP_FOR_TARGET) != 0 && stay_time <= 0 {
                    let mut rng = tick_rng_seed ^ ((i as u64).wrapping_mul(0x517c_c1b7_2722_0a95));
                    if next_rng(&mut rng) % 100 == 0 {
                        let r_dir = next_rng(&mut rng);
                        let wx = (10 + (r_dir % 21)) as f64;
                        let wz = (10 + ((r_dir >> 8) % 21)) as f64;
                        let sx = if (r_dir & (1 << 16)) != 0 { wx } else { -wx };
                        let sz = if (r_dir & (1 << 17)) != 0 { wz } else { -wz };
                        stay_time = 100 + (next_rng(&mut rng) % 101) as i32;
                        tx = x0 + sx;
                        ty = y0 + rand_y_offset(&mut rng);
                        tz = z0 + sz;
                        has_target = true;
                        target_changed = true;
                    } else if move_time <= 0 || !has_target {
                        let r_dir = next_rng(&mut rng);
                        let wx = (20 + (r_dir % 81)) as f64;
                        let wz = (20 + ((r_dir >> 8) % 81)) as f64;
                        let sx = if (r_dir & (1 << 16)) != 0 { wx } else { -wx };
                        let sz = if (r_dir & (1 << 17)) != 0 { wz } else { -wz };
                        stay_time = 0;
                        move_time = 100 + (next_rng(&mut rng) % 101) as i32;
                        tx = x0 + sx;
                        ty = y0;
                        tz = z0 + sz;
                        has_target = true;
                        target_changed = true;
                    }

                    // EntityJumping line 208: `if (this.target != null && (this.target instanceof EntityCreature || before != this.target))`
                    if has_target && target_changed {
                        let dtx = tx - x0;
                        let dty = ty - y0;
                        let dtz = tz - z0;
                        let diff = dtx.abs() + dtz.abs();
                        let dist_sq = dtx * dtx + dty * dty + dtz * dtz;
                        if diff == 0.0 || stay_time > 0 || dist_sq <= arch.stop_sq {
                            mx = 0.0;
                            mz = 0.0;
                        } else {
                            mx = arch.speed * 0.15 * (dtx / diff);
                            mz = arch.speed * 0.15 * (dtz / diff);
                        }
                        if stay_time <= 0 && diff != 0.0 {
                            if (flags & IN_CAN_ROTATE) == 0 {
                                out_flags[i] = OUT_FALLBACK_JAVA;
                                continue;
                            }
                            let target_yaw = fastmath_to_degrees(-fastmath_atan2(dtx / diff, dtz / diff));
                            let Some(next_yaw) = clamp_yaw_step(cur_yaw, target_yaw) else {
                                out_flags[i] = OUT_FALLBACK_JAVA;
                                continue;
                            };
                            cur_yaw = next_yaw;
                            yaw_changed = true;
                        }
                    }
                }
            }

            // EntityJumping.checkJump()
            let swim_y = if my == GRAV_X2 { y0 as i32 } else { (y0 + 0.8) as i32 };
            let swim_c = center_col.cell(flx, swim_y, flz);
            if swim_c == CELL_SPECIAL_FALLBACK {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            // Note: on clean dry mirror cells `canSwimIn` is guaranteed false (`isJump == false`),
            // and `EntityJumping.checkJump` checks `if (this.motionX > 0 || this.motionZ > 0)` strictly > 0!
            if my != GRAV_X2 && on_ground && (mx > 0.0 || mz > 0.0) {
                if my <= GRAV_X5 {
                    my = GRAV_X5;
                } else {
                    my += GRAV_QTR;
                }
            }

            let mut x1 = x0;
            let mut y1 = y0;
            let mut z1 = z0;
            let mut new_bb = bb;
            let mut collided_h = false;
            let mut collided_v = false;
            let mut moved = false;
            let mut fall_reset = false;

            let was_staying = stay_time > 0;
            let (step_dx, step_dy, step_dz) = if was_staying {
                stay_time -= 1;
                (0.0, my, 0.0)
            } else {
                (mx, my, mz)
            };

            if !(step_dy >= -10.0 && step_dy <= 10.0) {
                out_flags[i] = OUT_FALLBACK_JAVA;
                continue;
            }
            if step_dx != 0.0 || step_dy != 0.0 || step_dz != 0.0 {
                let before_x = x0 + step_dx;
                let before_z = z0 + step_dz;
                let Some((cdx, cdy, cdz, clipped_bb)) = clip_aabb_in_mirror(
                    &mut sc,
                    bb,
                    step_dx,
                    step_dy,
                    step_dz,
                    false,
                    world_min_y,
                    world_max_y,
                ) else {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                };
                x1 = x0 + cdx;
                y1 = y0 + cdy;
                z1 = z0 + cdz;
                new_bb = clipped_bb;
                moved = true;

                collided_v = step_dy != cdy;
                collided_h = step_dx != cdx || step_dz != cdz;
                on_ground = collided_v && step_dy < 0.0;
                if on_ground {
                    fall_reset = true;
                }
                if !was_staying && (before_x != x1 || before_z != z1) {
                    move_time -= 90;
                }
            }

            if has_follow && arch.is_hostile {
                let pdx = fx_t - x1;
                let pdy = fy_t - y1;
                let pdz = fz_t - z1;
                if pdx * pdx + pdy * pdy + pdz * pdz <= 1.05 {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
            }

            // Gravity update (`isJump` is always false on dry non-liquid mirror cells)
            if on_ground {
                my = 0.0;
            } else if my > NEG_GRAV_X4 {
                let hx = floor_d(x1);
                let hy = (y1 + 0.8) as i32;
                let hz = floor_d(z1);
                let hc = sc.cell(hx, hy, hz);
                if hc == CELL_SPECIAL_FALLBACK {
                    out_flags[i] = OUT_FALLBACK_JAVA;
                    continue;
                }
                my -= GRAV_F64;
            } else {
                my -= GRAV_F64;
            }

            if mx.abs() < 0.00001 {
                mx = 0.0;
            }
            if mz.abs() < 0.00001 {
                mz = 0.0;
            }

            let pos_changed = moved && (x1 != x0 || y1 != y0 || z1 != z0);
            if pos_changed {
                pos[p3] = x1;
                pos[p3 + 1] = y1;
                pos[p3 + 2] = z1;
                bbs[bb_base..bb_base + 6].copy_from_slice(&new_bb);
            }
            let mot_changed = mx.to_bits() != mx_in.to_bits()
                || my.to_bits() != my_in.to_bits()
                || mz.to_bits() != mz_in.to_bits();
            if mot_changed {
                mot[p3] = mx;
                mot[p3 + 1] = my;
                mot[p3 + 2] = mz;
            }
            if yaw_changed {
                yaws[i] = cur_yaw;
            }
            if target_changed {
                targets[p3] = tx;
                targets[p3 + 1] = ty;
                targets[p3 + 2] = tz;
            }
            let stay_move_changed = stay_time != stay_time_in || move_time != move_time_in;
            if stay_move_changed {
                stay_move[sm2] = stay_time;
                stay_move[sm2 + 1] = move_time;
            }

            let chunk_changed = pos_changed && ((floor_d(x1) >> 4) != center_cx || (floor_d(z1) >> 4) != center_cz);
            let mut of = OUT_FAST_COMMIT | OUT_IN_TICKING_RANGE;
            if on_ground { of |= OUT_ON_GROUND; }
            if collided_h { of |= OUT_COLLIDED_H; }
            if collided_v { of |= OUT_COLLIDED_V; }
            if moved { of |= OUT_MOVED; }
            if chunk_changed { of |= OUT_CHUNK_CHANGED; }
            if yaw_changed { of |= OUT_YAW_CHANGED; }
            if fall_reset { of |= OUT_FALL_RESET; }
            if target_changed { of |= OUT_TARGET_CHANGED; }
            if pos_changed { of |= OUT_POS_CHANGED; }
            if mot_changed { of |= OUT_MOT_CHANGED; }
            if stay_move_changed { of |= OUT_STAY_MOVE_CHANGED; }
            out_flags[i] = of;
            fast_committed += 1;
        }

        fast_committed
    })
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2,bmi1,bmi2")]
unsafe fn step_jumpers_avx2(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    target_ptr: *mut f64,
    follow_pos_ptr: *const f64,
    yaw_ptr: *mut f64,
    stay_move_ptr: *mut i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    players_ptr: *const f64,
    player_flags_ptr: *const u32,
    n_players: i32,
    players_epoch: u64,
    activation_range_sq: f64,
    world_min_y: i32,
    world_max_y: i32,
    tick_rng_seed: u64,
) -> i32 {
    unsafe {
        step_jumpers_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, target_ptr, follow_pos_ptr,
            yaw_ptr, stay_move_ptr, in_flags_ptr, out_flags_ptr,
            players_ptr, player_flags_ptr, n_players, players_epoch,
            activation_range_sq, world_min_y, world_max_y, tick_rng_seed,
        )
    }
}

ffi_export! { -1;
/// Single-call SoA batch `EntityJumping` step engine (`EntitySlime`, `EntityMagmaCube`,
/// `EntityRabbit`, `EntityFrog`) with `0-ULP` hop/chase/wander/AABB-clip parity.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_step_jumpers_batch(
    world: *const WorldMirror,
    first: i32,
    n: i32,
    pos_ptr: *mut f64,
    mot_ptr: *mut f64,
    bb_ptr: *mut f64,
    target_ptr: *mut f64,
    follow_pos_ptr: *const f64,
    yaw_ptr: *mut f64,
    stay_move_ptr: *mut i32,
    in_flags_ptr: *const u32,
    out_flags_ptr: *mut u32,
    players_ptr: *const f64,
    player_flags_ptr: *const u32,
    n_players: i32,
    players_epoch: u64,
    activation_range_sq: f64,
    world_min_y: i32,
    world_max_y: i32,
    tick_rng_seed: u64,
) -> i32 {
    #[cfg(target_arch = "x86_64")]
    if std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
    {
        return unsafe {
            step_jumpers_avx2(
                world, first, n, pos_ptr, mot_ptr, bb_ptr, target_ptr, follow_pos_ptr,
                yaw_ptr, stay_move_ptr, in_flags_ptr, out_flags_ptr,
                players_ptr, player_flags_ptr, n_players, players_epoch,
                activation_range_sq, world_min_y, world_max_y, tick_rng_seed,
            )
        };
    }
    unsafe {
        step_jumpers_core(
            world, first, n, pos_ptr, mot_ptr, bb_ptr, target_ptr, follow_pos_ptr,
            yaw_ptr, stay_move_ptr, in_flags_ptr, out_flags_ptr,
            players_ptr, player_flags_ptr, n_players, players_epoch,
            activation_range_sq, world_min_y, world_max_y, tick_rng_seed,
        )
    }
}
}

// ---------- Off-Heap A* Walker Pathfinder (WalkerRouteFinder) ----------

const DIRECT_COST: i32 = 10;
const DIAG_COST: i32 = 14;
const MAX_ASTAR_NODES: usize = 512;

#[derive(Clone, Copy)]
struct AStarNode {
    x: i32,
    y: i32,
    z: i32,
    g: i32,
    f: i32,
    parent: i32,
    closed: bool,
}

struct AStarWorkspace {
    nodes: Vec<AStarNode>,
    heap: Vec<(i32, u32)>,
    ht_keys: Vec<u64>,
    ht_vals: Vec<u32>,
}

impl AStarWorkspace {
    fn new() -> Self {
        Self {
            nodes: Vec::with_capacity(MAX_ASTAR_NODES),
            heap: Vec::with_capacity(MAX_ASTAR_NODES),
            ht_keys: vec![0u64; 1024],
            ht_vals: vec![0u32; 1024],
        }
    }

    fn reset(&mut self) {
        self.nodes.clear();
        self.heap.clear();
        self.ht_vals.fill(0);
    }

    #[inline(always)]
    fn pack_xyz(x: i32, y: i32, z: i32) -> u64 {
        let gx = (x as i64 & 0x3FF_FFFF) as u64;
        let gz = (z as i64 & 0x3FF_FFFF) as u64;
        let gy = (y as i64 & 0xFFF) as u64;
        (gx << 38) | (gz << 12) | gy
    }

    #[inline(always)]
    fn ht_get(&self, key: u64) -> Option<usize> {
        let mask = self.ht_vals.len() - 1;
        let mut h = hash_u64(key) & mask;
        loop {
            let v = unsafe { *self.ht_vals.get_unchecked(h) };
            if v == 0 {
                return None;
            }
            if unsafe { *self.ht_keys.get_unchecked(h) } == key {
                return Some((v - 1) as usize);
            }
            h = (h + 1) & mask;
        }
    }

    #[inline(always)]
    fn ht_insert(&mut self, key: u64, node_idx: usize) {
        let mask = self.ht_vals.len() - 1;
        let mut h = hash_u64(key) & mask;
        while unsafe { *self.ht_vals.get_unchecked(h) } != 0 {
            h = (h + 1) & mask;
        }
        unsafe {
            *self.ht_keys.get_unchecked_mut(h) = key;
            *self.ht_vals.get_unchecked_mut(h) = (node_idx + 1) as u32;
        }
    }

    #[inline(always)]
    fn heap_push(&mut self, f: i32, idx: u32) {
        let mut k = self.heap.len();
        self.heap.push((f, idx));
        while k > 0 {
            let p = (k - 1) >> 1;
            if self.heap[p].0 <= f {
                break;
            }
            self.heap[k] = self.heap[p];
            k = p;
        }
        self.heap[k] = (f, idx);
    }

    #[inline(always)]
    fn heap_pop(&mut self) -> Option<(i32, u32)> {
        if self.heap.is_empty() {
            return None;
        }
        let top = self.heap[0];
        let last = self.heap.pop().unwrap();
        let n = self.heap.len();
        if n > 0 {
            let mut k = 0;
            let half = n >> 1;
            while k < half {
                let mut child = (k << 1) + 1;
                let right = child + 1;
                if right < n && self.heap[right].0 < self.heap[child].0 {
                    child = right;
                }
                if last.0 <= self.heap[child].0 {
                    break;
                }
                self.heap[k] = self.heap[child];
                k = child;
            }
            self.heap[k] = last;
        }
        Some(top)
    }
}

thread_local! {
    static ASTAR_WS: RefCell<AStarWorkspace> = RefCell::new(AStarWorkspace::new());
}

#[inline(always)]
fn astar_position_in_bounds(x: i32, y: i32, z: i32) -> bool {
    x.unsigned_abs() <= 30_000_512 && z.unsigned_abs() <= 30_000_512 && (-2048..=2048).contains(&y)
}

#[inline(always)]
fn heuristic(x: i32, y: i32, z: i32, gx: i32, gy: i32, gz: i32) -> i32 {
    let dx = (gx as i64 - x as i64).abs();
    let dy = (gy as i64 - y as i64).abs();
    let dz = (gz as i64 - z as i64).abs();
    let min_xz = dx.min(dz);
    let max_xz = dx.max(dz);
    let h = min_xz * DIAG_COST as i64 + (max_xz - min_xz + dy) * DIRECT_COST as i64;
    h.min(i64::from(i32::MAX / 2)) as i32
}

#[inline(always)]
fn resolve_stand_y(sc: &mut ChunkCache<'_>, x: i32, base_y: i32, z: i32, max_drop: i32) -> Result<Option<i32>, ()> {
    let Some(col) = sc.column(x >> 4, z >> 4) else {
        return Err(());
    };
    let lx = (x & 15) as usize;
    let lz = (z & 15) as usize;
    let c0 = col.cell(lx, base_y, lz);
    let c1 = col.cell(lx, base_y + 1, lz);
    if c0 == CELL_SPECIAL_FALLBACK || c1 == CELL_SPECIAL_FALLBACK {
        return Err(());
    }
    if is_passable_clean(c0) && is_passable_clean(c1) {
        for d in 0..=max_drop {
            let fy = base_y - d;
            let floor_c = col.cell(lx, fy - 1, lz);
            if floor_c == CELL_SPECIAL_FALLBACK {
                return Err(());
            }
            if is_solid_full(floor_c) {
                return Ok(Some(fy));
            }
            if !is_passable_clean(floor_c) {
                return Ok(None);
            }
        }
        return Ok(None);
    }
    if is_solid_full(c0) && is_passable_clean(c1) {
        let c2 = col.cell(lx, base_y + 2, lz);
        if c2 == CELL_SPECIAL_FALLBACK {
            return Err(());
        }
        if is_passable_clean(c2) {
            return Ok(Some(base_y + 1));
        }
    }
    Ok(None)
}

ffi_export! { -1;
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_astar_walker(
    world: *const WorldMirror,
    sx: i32,
    sy: i32,
    sz: i32,
    gx: i32,
    gy: i32,
    gz: i32,
    max_search_nodes: i32,
    out_xyz_ptr: *mut i32,
    max_waypoints: i32,
) -> i32 {
    if world.is_null() || out_xyz_ptr.is_null() || max_waypoints <= 0 || max_search_nodes <= 0
        || !astar_position_in_bounds(sx, sy, sz) || !astar_position_in_bounds(gx, gy, gz)
    {
        return -1;
    }
    let w = unsafe { &*world };
    let out = unsafe { std::slice::from_raw_parts_mut(out_xyz_ptr, (max_waypoints as usize) * 3) };
    let limit = (max_search_nodes as usize).min(MAX_ASTAR_NODES);

    ASTAR_WS.with(|cell| {
        let mut ws = cell.borrow_mut();
        ws.reset();
        let mut sc = ChunkCache::new(w);

        let h0 = heuristic(sx, sy, sz, gx, gy, gz);
        let k0 = AStarWorkspace::pack_xyz(sx, sy, sz);
        ws.nodes.push(AStarNode {
            x: sx,
            y: sy,
            z: sz,
            g: 0,
            f: h0,
            parent: -1,
            closed: false,
        });
        ws.ht_insert(k0, 0);
        ws.heap_push(h0, 0);

        const DIRS: [(i32, i32, i32); 8] = [
            (1, 0, DIRECT_COST),
            (-1, 0, DIRECT_COST),
            (0, 1, DIRECT_COST),
            (0, -1, DIRECT_COST),
            (1, 1, DIAG_COST),
            (1, -1, DIAG_COST),
            (-1, 1, DIAG_COST),
            (-1, -1, DIAG_COST),
        ];

        let mut best_idx = 0usize;
        let mut best_h = h0;
        let mut goal_idx: Option<usize> = None;
        let mut expanded = 0usize;

        while let Some((popped_f, idx_u)) = ws.heap_pop() {
            let idx = idx_u as usize;
            let cur = ws.nodes[idx];
            if cur.closed || popped_f > cur.f {
                continue;
            }
            ws.nodes[idx].closed = true;
            expanded += 1;

            if cur.x == gx && cur.y == gy && cur.z == gz {
                goal_idx = Some(idx);
                break;
            }
            if expanded >= limit || ws.nodes.len() + 8 >= MAX_ASTAR_NODES {
                break;
            }

            for &(dx, dz, step_cost) in &DIRS {
                let nx = cur.x + dx;
                let nz = cur.z + dz;
                if dx != 0 && dz != 0 {
                    let fx_c0 = sc.cell(cur.x + dx, cur.y, cur.z);
                    let fx_c1 = sc.cell(cur.x + dx, cur.y + 1, cur.z);
                    let fz_c0 = sc.cell(cur.x, cur.y, cur.z + dz);
                    let fz_c1 = sc.cell(cur.x, cur.y + 1, cur.z + dz);
                    if fx_c0 == CELL_SPECIAL_FALLBACK
                        || fx_c1 == CELL_SPECIAL_FALLBACK
                        || fz_c0 == CELL_SPECIAL_FALLBACK
                        || fz_c1 == CELL_SPECIAL_FALLBACK
                    {
                        return -1;
                    }
                    if !is_passable_clean(fx_c0)
                        || !is_passable_clean(fx_c1)
                        || !is_passable_clean(fz_c0)
                        || !is_passable_clean(fz_c1)
                    {
                        continue;
                    }
                }

                let ny = match resolve_stand_y(&mut sc, nx, cur.y, nz, 3) {
                    Ok(Some(y)) => y,
                    Ok(None) => continue,
                    Err(()) => return -1,
                };
                if ny > cur.y {
                    let head_c = sc.cell(cur.x, cur.y + 2, cur.z);
                    if head_c == CELL_SPECIAL_FALLBACK {
                        return -1;
                    }
                    if !is_passable_clean(head_c) {
                        continue;
                    }
                }

                let ng = cur.g + step_cost;
                let nk = AStarWorkspace::pack_xyz(nx, ny, nz);
                if let Some(existing) = ws.ht_get(nk) {
                    if ws.nodes[existing].closed || ng >= ws.nodes[existing].g {
                        continue;
                    }
                    let nh = heuristic(nx, ny, nz, gx, gy, gz);
                    let nf = ng + nh;
                    ws.nodes[existing].g = ng;
                    ws.nodes[existing].f = nf;
                    ws.nodes[existing].parent = idx as i32;
                    ws.heap_push(nf, existing as u32);
                } else {
                    let nh = heuristic(nx, ny, nz, gx, gy, gz);
                    let nf = ng + nh;
                    let nidx = ws.nodes.len();
                    ws.nodes.push(AStarNode {
                        x: nx,
                        y: ny,
                        z: nz,
                        g: ng,
                        f: nf,
                        parent: idx as i32,
                        closed: false,
                    });
                    ws.ht_insert(nk, nidx);
                    ws.heap_push(nf, nidx as u32);
                    if nh < best_h {
                        best_h = nh;
                        best_idx = nidx;
                    }
                }
            }
        }

        let Some(end_idx) = goal_idx else {
            return if best_idx == 0 { ASTAR_CERTIFIED_UNREACHABLE } else { -1 };
        };
        if end_idx == 0 {
            return 0;
        }
        let mut rev = [0usize; MAX_ASTAR_NODES];
        let mut len = 0usize;
        let mut cur = end_idx as i32;
        while cur > 0 && len < MAX_ASTAR_NODES {
            rev[len] = cur as usize;
            len += 1;
            cur = ws.nodes[cur as usize].parent;
        }
        let emit = len.min(max_waypoints as usize);
        for i in 0..emit {
            let node = ws.nodes[rev[len - 1 - i]];
            out[i * 3] = node.x;
            out[i * 3 + 1] = node.y;
            out[i * 3 + 2] = node.z;
        }
        emit as i32
    })
}
}

pub const ASTAR_CERTIFIED_UNREACHABLE: i32 = -2;
pub const ASTAR_CERTIFIED_UNREACHABLE_SINGLE_CHUNK: i32 = -3;

#[inline(always)]
fn safe_heuristic(x: i32, y: i32, z: i32, gx: i32, gy: i32, gz: i32) -> i32 {
    let dx = (gx as i64 - x as i64).abs();
    let dy = (gy as i64 - y as i64).abs();
    let dz = (gz as i64 - z as i64).abs();
    (10 * (dx + dz) + 11 * dy).min(i64::from(i32::MAX / 2)) as i32
}

#[inline(always)]
fn safe_cell_checked(
    sc: &mut ChunkCache<'_>,
    x: i32,
    y: i32,
    z: i32,
    start_cx: i32,
    start_cz: i32,
    single_chunk: &mut bool,
) -> Result<u8, ()> {
    let cx = x >> 4;
    let cz = z >> 4;
    if cx != start_cx || cz != start_cz {
        *single_chunk = false;
    }
    let Some(col) = sc.column(cx, cz) else {
        return Err(());
    };
    let c = col.cell((x & 15) as usize, y, (z & 15) as usize);
    if c == CELL_SPECIAL_FALLBACK {
        return Err(());
    }
    Ok(c)
}

#[inline(always)]
fn safe_walkable_offset(
    sc: &mut ChunkCache<'_>,
    x: i32,
    base_y: i32,
    z: i32,
    start_cx: i32,
    start_cz: i32,
    single_chunk: &mut bool,
) -> Result<Option<i32>, ()> {
    let cx = x >> 4;
    let cz = z >> 4;
    if cx != start_cx || cz != start_cz {
        *single_chunk = false;
    }
    let Some(col) = sc.column(cx, cz) else {
        return Err(());
    };
    let lx = (x & 15) as usize;
    let lz = (z & 15) as usize;
    let min_y = base_y - 4;
    let mut y = base_y;
    while y >= min_y {
        let c = col.cell(lx, y, lz);
        if c == CELL_SPECIAL_FALLBACK {
            return Err(());
        }
        if is_passable_clean(c) {
            y -= 1;
            continue;
        }
        if is_solid_full(c) {
            let offset = (y + 1) - base_y;
            if (-3..=1).contains(&offset) {
                return Ok(Some(offset));
            }
            return Ok(None);
        }
        return Err(());
    }
    Ok(None)
}

#[inline(always)]
fn safe_column_clear(
    sc: &mut ChunkCache<'_>,
    x: i32,
    base_y: i32,
    z: i32,
    need_two_high: bool,
    require_support: bool,
    start_cx: i32,
    start_cz: i32,
    single_chunk: &mut bool,
) -> Result<bool, ()> {
    let floor_c = safe_cell_checked(sc, x, base_y - 1, z, start_cx, start_cz, single_chunk)?;
    if require_support && !is_solid_full(floor_c) {
        return Ok(false);
    }
    let c0 = safe_cell_checked(sc, x, base_y, z, start_cx, start_cz, single_chunk)?;
    if !is_passable_clean(c0) {
        return Ok(false);
    }
    if need_two_high {
        let c1 = safe_cell_checked(sc, x, base_y + 1, z, start_cx, start_cz, single_chunk)?;
        if !is_passable_clean(c1) {
            return Ok(false);
        }
    }
    Ok(true)
}

ffi_export! { -1;
/// Exact off-heap Safe-Routing A* pathfinder matching `WalkerRouteFinder` when `mobAiSafeRoutes = true`
/// for actors with `width * scale < 1.0` and `height * scale <= 2.0`.
///
/// Return values:
/// - `> 0`: exact waypoint count written to `out_xyz_ptr` (`[x, y, z] * count`, reaching `(gx, gy, gz)`)
/// - `-1`: invalid args, unsynced chunk, or any `CELL_SPECIAL_FALLBACK` (slab/stair/fence/trapdoor/hazard)
///         encountered -> caller falls back to Java `WalkerRouteFinder` with zero behavioral drift
/// - `-2` (`ASTAR_CERTIFIED_UNREACHABLE`): search exhausted cleanly across multiple mirrored chunks with
///         zero `CELL_SPECIAL_FALLBACK` cells and no path to `(gx, gy, gz)`
/// - `-3` (`ASTAR_CERTIFIED_UNREACHABLE_SINGLE_CHUNK`): same as `-2`, and every touched cell stayed inside
///         the starting chunk `(sx >> 4, sz >> 4)` (eligible for `FailedSearch` retry memo)
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_astar_safe_walker(
    world: *const WorldMirror,
    sx: i32,
    sy: i32,
    sz: i32,
    gx: i32,
    gy: i32,
    gz: i32,
    need_two_high: i32,
    max_search_nodes: i32,
    out_xyz_ptr: *mut i32,
    max_waypoints: i32,
) -> i32 {
    if world.is_null() || out_xyz_ptr.is_null() || max_waypoints <= 0 || max_search_nodes <= 0
        || !astar_position_in_bounds(sx, sy, sz) || !astar_position_in_bounds(gx, gy, gz)
    {
        return -1;
    }
    let w = unsafe { &*world };
    let out = unsafe { std::slice::from_raw_parts_mut(out_xyz_ptr, (max_waypoints as usize) * 3) };
    let limit = (max_search_nodes as usize).min(MAX_ASTAR_NODES.saturating_sub(16));
    let two_high = need_two_high != 0;
    let start_cx = sx >> 4;
    let start_cz = sz >> 4;

    ASTAR_WS.with(|cell| {
        let mut ws = cell.borrow_mut();
        ws.reset();
        let mut sc = ChunkCache::new(w);
        let mut single_chunk = (gx >> 4) == start_cx && (gz >> 4) == start_cz;

        // Verify start & goal columns in mirror so hazards/slabs at endpoints trigger `-1` fallback.
        match safe_column_clear(&mut sc, sx, sy, sz, two_high, false, start_cx, start_cz, &mut single_chunk) {
            Ok(_) => {}
            Err(()) => return -1,
        }
        match safe_column_clear(&mut sc, gx, gy, gz, two_high, true, start_cx, start_cz, &mut single_chunk) {
            Ok(true) => {}
            Ok(false) => {
                return if single_chunk {
                    ASTAR_CERTIFIED_UNREACHABLE_SINGLE_CHUNK
                } else {
                    ASTAR_CERTIFIED_UNREACHABLE
                };
            }
            Err(()) => return -1,
        }

        let h0 = safe_heuristic(sx, sy, sz, gx, gy, gz);
        let k0 = AStarWorkspace::pack_xyz(sx, sy, sz);
        ws.nodes.push(AStarNode {
            x: sx,
            y: sy,
            z: sz,
            g: 0,
            f: h0,
            parent: -1,
            closed: false,
        });
        ws.ht_insert(k0, 0);
        ws.heap_push(h0, 0);

        let mut goal_idx: Option<usize> = None;
        let mut expanded = 0usize;

        while let Some((popped_f, idx_u)) = ws.heap_pop() {
            let idx = idx_u as usize;
            let cur = ws.nodes[idx];
            if cur.closed || popped_f > cur.f {
                continue;
            }
            ws.nodes[idx].closed = true;
            if cur.x == gx && cur.y == gy && cur.z == gz {
                goal_idx = Some(idx);
                break;
            }
            expanded += 1;

            // Exact cardinal order matching WalkerRouteFinder.putNeighborNodeIntoOpen: E, S, W, N
            let off_e = match safe_walkable_offset(&mut sc, cur.x + 1, cur.y, cur.z, start_cx, start_cz, &mut single_chunk) {
                Ok(v) => v,
                Err(()) => return -1,
            };
            let off_s = match safe_walkable_offset(&mut sc, cur.x, cur.y, cur.z + 1, start_cx, start_cz, &mut single_chunk) {
                Ok(v) => v,
                Err(()) => return -1,
            };
            let off_w = match safe_walkable_offset(&mut sc, cur.x - 1, cur.y, cur.z, start_cx, start_cz, &mut single_chunk) {
                Ok(v) => v,
                Err(()) => return -1,
            };
            let off_n = match safe_walkable_offset(&mut sc, cur.x, cur.y, cur.z - 1, start_cx, start_cz, &mut single_chunk) {
                Ok(v) => v,
                Err(()) => return -1,
            };

            let mut cands: [(i32, i32, i32, i32); 8] = [(0, 0, 0, 0); 8];
            let mut n_cands = 0usize;
            if let Some(dy) = off_e { cands[n_cands] = (1, dy, 0, DIRECT_COST); n_cands += 1; }
            if let Some(dy) = off_s { cands[n_cands] = (0, dy, 1, DIRECT_COST); n_cands += 1; }
            if let Some(dy) = off_w { cands[n_cands] = (-1, dy, 0, DIRECT_COST); n_cands += 1; }
            if let Some(dy) = off_n { cands[n_cands] = (0, dy, -1, DIRECT_COST); n_cands += 1; }

            if off_n.is_some() && off_e.is_some() {
                match safe_walkable_offset(&mut sc, cur.x + 1, cur.y, cur.z - 1, start_cx, start_cz, &mut single_chunk) {
                    Ok(Some(dy)) => { cands[n_cands] = (1, dy, -1, DIAG_COST); n_cands += 1; }
                    Ok(None) => {}
                    Err(()) => return -1,
                }
            }
            if off_e.is_some() && off_s.is_some() {
                match safe_walkable_offset(&mut sc, cur.x + 1, cur.y, cur.z + 1, start_cx, start_cz, &mut single_chunk) {
                    Ok(Some(dy)) => { cands[n_cands] = (1, dy, 1, DIAG_COST); n_cands += 1; }
                    Ok(None) => {}
                    Err(()) => return -1,
                }
            }
            if off_w.is_some() && off_s.is_some() {
                match safe_walkable_offset(&mut sc, cur.x - 1, cur.y, cur.z + 1, start_cx, start_cz, &mut single_chunk) {
                    Ok(Some(dy)) => { cands[n_cands] = (-1, dy, 1, DIAG_COST); n_cands += 1; }
                    Ok(None) => {}
                    Err(()) => return -1,
                }
            }
            if off_w.is_some() && off_n.is_some() {
                match safe_walkable_offset(&mut sc, cur.x - 1, cur.y, cur.z - 1, start_cx, start_cz, &mut single_chunk) {
                    Ok(Some(dy)) => { cands[n_cands] = (-1, dy, -1, DIAG_COST); n_cands += 1; }
                    Ok(None) => {}
                    Err(()) => return -1,
                }
            }

            for &(dx, dy, dz, step_cost) in &cands[..n_cands] {
                let nx = cur.x + dx;
                let ny = cur.y + dy;
                let nz = cur.z + dz;
                let nk = AStarWorkspace::pack_xyz(nx, ny, nz);
                if let Some(existing) = ws.ht_get(nk) {
                    if ws.nodes[existing].closed {
                        continue;
                    }
                }
                // 1. `isPassable` (`isSafePosition(nx + 0.5, ny, nz + 0.5, requireSupport = true)`)
                match safe_column_clear(&mut sc, nx, ny, nz, two_high, true, start_cx, start_cz, &mut single_chunk) {
                    Ok(true) => {}
                    Ok(false) => continue,
                    Err(()) => return -1,
                }
                // 2. `safeStep`: swept volume at `top_y = cur.y.max(ny)` across touched columns + midpoint landing support
                let top_y = cur.y.max(ny);
                match safe_column_clear(&mut sc, cur.x, top_y, cur.z, two_high, false, start_cx, start_cz, &mut single_chunk) {
                    Ok(true) => {}
                    Ok(false) => continue,
                    Err(()) => return -1,
                }
                if top_y != ny {
                    match safe_column_clear(&mut sc, nx, top_y, nz, two_high, false, start_cx, start_cz, &mut single_chunk) {
                        Ok(true) => {}
                        Ok(false) => continue,
                        Err(()) => return -1,
                    }
                }
                if dx != 0 && dz != 0 {
                    match safe_column_clear(&mut sc, cur.x + dx, top_y, cur.z, two_high, false, start_cx, start_cz, &mut single_chunk) {
                        Ok(true) => {}
                        Ok(false) => continue,
                        Err(()) => return -1,
                    }
                    match safe_column_clear(&mut sc, cur.x, top_y, cur.z + dz, two_high, false, start_cx, start_cz, &mut single_chunk) {
                        Ok(true) => {}
                        Ok(false) => continue,
                        Err(()) => return -1,
                    }
                }
                let mid_x = cur.x.max(nx);
                let mid_z = cur.z.max(nz);
                match safe_walkable_offset(&mut sc, mid_x, top_y, mid_z, start_cx, start_cz, &mut single_chunk) {
                    Ok(Some(_)) => {}
                    Ok(None) => continue,
                    Err(()) => return -1,
                }

                let ng = cur.g + step_cost;
                if let Some(existing) = ws.ht_get(nk) {
                    if ng >= ws.nodes[existing].g {
                        continue;
                    }
                    let nh = safe_heuristic(nx, ny, nz, gx, gy, gz);
                    let nf = ng + nh;
                    ws.nodes[existing].g = ng;
                    ws.nodes[existing].f = nf;
                    ws.nodes[existing].parent = idx as i32;
                    ws.heap_push(nf, existing as u32);
                } else {
                    if ws.nodes.len() + 1 >= MAX_ASTAR_NODES {
                        return -1;
                    }
                    let nh = safe_heuristic(nx, ny, nz, gx, gy, gz);
                    let nf = ng + nh;
                    let nidx = ws.nodes.len();
                    ws.nodes.push(AStarNode {
                        x: nx,
                        y: ny,
                        z: nz,
                        g: ng,
                        f: nf,
                        parent: idx as i32,
                        closed: false,
                    });
                    ws.ht_insert(nk, nidx);
                    ws.heap_push(nf, nidx as u32);
                }
            }

            if expanded > limit {
                break;
            }
        }

        let Some(end_idx) = goal_idx else {
            return if single_chunk {
                ASTAR_CERTIFIED_UNREACHABLE_SINGLE_CHUNK
            } else {
                ASTAR_CERTIFIED_UNREACHABLE
            };
        };
        if end_idx == 0 {
            return 0;
        }
        let mut rev = [0usize; MAX_ASTAR_NODES];
        let mut len = 0usize;
        let mut cur = end_idx as i32;
        while cur > 0 && len < MAX_ASTAR_NODES {
            rev[len] = cur as usize;
            len += 1;
            cur = ws.nodes[cur as usize].parent;
        }
        if len > max_waypoints as usize {
            return -1;
        }
        for i in 0..len {
            let node = ws.nodes[rev[len - 1 - i]];
            out[i * 3] = node.x;
            out[i * 3 + 1] = node.y;
            out[i * 3 + 2] = node.z;
        }
        len as i32
    })
}
}

const EXPLOSION_RAY_COUNT: usize = 1352;
const EXPLOSION_DENSE_SIDE: i32 = 32;
const EXPLOSION_DENSE_MASK: i32 = EXPLOSION_DENSE_SIDE - 1;
const EXPLOSION_DENSE_VOL: usize = 32 * 32 * 32; // 32,768
const EXPLOSION_STEP_LEN: f64 = 0.3;
const EXPLOSION_UNLOADED_SENTINEL: f64 = -2.0;

fn explosion_ray_steps() -> &'static [f64; EXPLOSION_RAY_COUNT * 3] {
    static RAY_STEPS: std::sync::OnceLock<Box<[f64; EXPLOSION_RAY_COUNT * 3]>> =
        std::sync::OnceLock::new();
    RAY_STEPS.get_or_init(|| {
        let mut steps = Box::new([0.0f64; EXPLOSION_RAY_COUNT * 3]);
        let mut idx = 0usize;
        for i in 0..16 {
            for j in 0..16 {
                for k in 0..16 {
                    if i == 0 || i == 15 || j == 0 || j == 15 || k == 0 || k == 15 {
                        let vx = (i as f64) / 15.0 * 2.0 - 1.0;
                        let vy = (j as f64) / 15.0 * 2.0 - 1.0;
                        let vz = (k as f64) / 15.0 * 2.0 - 1.0;
                        let len = (vx * vx + vy * vy + vz * vz).sqrt();
                        steps[idx] = (vx / len) * EXPLOSION_STEP_LEN;
                        steps[idx + 1] = (vy / len) * EXPLOSION_STEP_LEN;
                        steps[idx + 2] = (vz / len) * EXPLOSION_STEP_LEN;
                        idx += 3;
                    }
                }
            }
        }
        steps
    })
}

#[inline(always)]
fn empty_height_ray_steps(y: f64, step_y: f64, min_block_y: i32, max_block_y: i32) -> i64 {
    const MAX_SKIP_F64: f64 = 4.5e18;
    if y < (min_block_y as f64) && step_y > 0.0 {
        let raw = (((min_block_y as f64) - y) / step_y).ceil();
        if !raw.is_finite() || raw >= MAX_SKIP_F64 {
            return i64::MAX / 2;
        }
        return 1i64.max(raw as i64);
    }
    let upper = (max_block_y as f64) + 1.0;
    if y >= upper && step_y < 0.0 {
        let raw = ((y - upper) / -step_y).floor();
        if !raw.is_finite() || raw >= MAX_SKIP_F64 {
            return i64::MAX / 2;
        }
        return 1i64.max((raw as i64).saturating_add(1));
    }
    1
}

#[inline(always)]
fn has_safe_ray_force(previous: f64, current: f64, decay: f64) -> bool {
    current.is_finite() && current <= previous && (current <= 0.0 || (current - decay < current))
}

ffi_export! { -1;
/// Exact IEEE-754 1,352-ray 3D explosion marcher over a pre-populated `32x32x32` resistance cube.
///
/// Cell index layout matches `Explosion.explodeADense`: `(dx << 10) | (dz << 5) | dy` where
/// `dx = bx - origin_x`, `dy = by - origin_y`, `dz = bz - origin_z`.
///
/// Sentinels in `dense_res`:
/// - `f64::NEG_INFINITY`: AIR (no blast resistance penalty, no hit)
/// - `-2.0` (`EXPLOSION_UNLOADED_SENTINEL`): unloaded or placeholder chunk column under `loadedOnly` -> ray breaks
/// - `f64::NAN` (or outside `0..32` cube): unpopulated cell -> returns `-3` so Java falls back cleanly
/// - `>= 0.0` finite: canonical blast resistance (`blast_force -= (res / 5.0 + 0.3) * 0.3`)
///
/// Returns `hit_count` (`0..=out_hits_cap`) of newly hit `cell_idx` values in exact ray discovery
/// order, `-1` on invalid arguments, `-2` on `hasSafeRayForce` numerical refusal, or `-3` on
/// unpopulated/out-of-grid cell bailout.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_explosion_rays(
    source_x: f64,
    source_y: f64,
    source_z: f64,
    ray_decay: f64,
    min_block_y: i32,
    max_block_y: i32,
    origin_x: i32,
    origin_y: i32,
    origin_z: i32,
    gen_id: i32,
    dense_res_ptr: *const f64,
    hit_stamp_ptr: *mut i32,
    ray_forces_ptr: *const f64,
    out_hits_ptr: *mut i32,
    out_hits_cap: i32,
) -> i32 {
    if dense_res_ptr.is_null()
        || hit_stamp_ptr.is_null()
        || ray_forces_ptr.is_null()
        || out_hits_ptr.is_null()
        || out_hits_cap <= 0
        || min_block_y > max_block_y
        || !source_x.is_finite()
        || !source_y.is_finite()
        || !source_z.is_finite()
        || !ray_decay.is_finite()
        || ray_decay <= 0.0
    {
        return -1;
    }
    let hs_start = hit_stamp_ptr as usize;
    let hs_end = hs_start.saturating_add(EXPLOSION_DENSE_VOL * std::mem::size_of::<i32>());
    let oh_start = out_hits_ptr as usize;
    let oh_end = oh_start.saturating_add((out_hits_cap as usize).saturating_mul(std::mem::size_of::<i32>()));
    if hs_start < oh_end && oh_start < hs_end {
        return -1;
    }
    let dense_res = unsafe { std::slice::from_raw_parts(dense_res_ptr, EXPLOSION_DENSE_VOL) };
    let hit_stamp = unsafe { std::slice::from_raw_parts_mut(hit_stamp_ptr, EXPLOSION_DENSE_VOL) };
    let ray_forces = unsafe { std::slice::from_raw_parts(ray_forces_ptr, EXPLOSION_RAY_COUNT) };
    let out_hits = unsafe { std::slice::from_raw_parts_mut(out_hits_ptr, out_hits_cap as usize) };
    let steps = explosion_ray_steps();

    let mut hit_count = 0usize;
    let cap = out_hits.len();

    for ray_idx in 0..EXPLOSION_RAY_COUNT {
        let r3 = ray_idx * 3;
        let step_x = steps[r3];
        let step_y = steps[r3 + 1];
        let step_z = steps[r3 + 2];
        let mut pointer_x = source_x;
        let mut pointer_y = source_y;
        let mut pointer_z = source_z;
        let mut last_bx = i32::MIN;
        let mut last_by = i32::MIN;
        let mut last_bz = i32::MIN;
        let mut last_cell_idx = 0usize;
        let mut last_res = f64::NAN;
        let mut has_last = false;

        const MIN_I32_SAFE: f64 = (i32::MIN as f64) + 2.0;
        const MAX_I32_SAFE: f64 = (i32::MAX as f64) - 2.0;
        let mut blast_force = ray_forces[ray_idx];
        while blast_force > 0.0 {
            let prev_force = blast_force;
            if !(pointer_x >= MIN_I32_SAFE
                && pointer_x <= MAX_I32_SAFE
                && pointer_y >= MIN_I32_SAFE
                && pointer_y <= MAX_I32_SAFE
                && pointer_z >= MIN_I32_SAFE
                && pointer_z <= MAX_I32_SAFE)
            {
                return -3;
            }
            let ix = pointer_x as i32;
            let iy = pointer_y as i32;
            let iz = pointer_z as i32;
            let bx = if pointer_x >= (ix as f64) { ix } else { ix - 1 };
            let by = if pointer_y >= (iy as f64) { iy } else { iy - 1 };
            let bz = if pointer_z >= (iz as f64) { iz } else { iz - 1 };

            if by < min_block_y || by > max_block_y {
                if (by < min_block_y && step_y <= 0.0) || (by > max_block_y && step_y >= 0.0) {
                    break;
                }
                let skipped = empty_height_ray_steps(pointer_y, step_y, min_block_y, max_block_y) - 1;
                let empty_decay = (skipped as f64) * ray_decay;
                if empty_decay >= blast_force {
                    break;
                }
                blast_force -= empty_decay;
                let sk_f = skipped as f64;
                pointer_x += step_x * sk_f;
                pointer_y += step_y * sk_f;
                pointer_z += step_z * sk_f;
                has_last = false;
            } else {
                let (res, cell_idx) = if has_last && bx == last_bx && by == last_by && bz == last_bz {
                    (last_res, last_cell_idx)
                } else {
                    let dx = bx.wrapping_sub(origin_x);
                    let dy = by.wrapping_sub(origin_y);
                    let dz = bz.wrapping_sub(origin_z);
                    if ((dx | dy | dz) & !EXPLOSION_DENSE_MASK) != 0 {
                        return -3;
                    }
                    let c_idx = ((dx as usize) << 10) | ((dz as usize) << 5) | (dy as usize);
                    let r = dense_res[c_idx];
                    if r == EXPLOSION_UNLOADED_SENTINEL {
                        break;
                    }
                    if r.is_nan() {
                        return -3;
                    }
                    last_bx = bx;
                    last_by = by;
                    last_bz = bz;
                    last_cell_idx = c_idx;
                    last_res = r;
                    has_last = true;
                    (r, c_idx)
                };

                if res != f64::NEG_INFINITY {
                    blast_force -= (res / 5.0 + 0.3) * EXPLOSION_STEP_LEN;
                    if blast_force > 0.0 && hit_stamp[cell_idx] != gen_id {
                        if hit_count >= cap {
                            return -3;
                        }
                        hit_stamp[cell_idx] = gen_id;
                        out_hits[hit_count] = cell_idx as i32;
                        hit_count += 1;
                    }
                }
            }

            if !has_safe_ray_force(prev_force, blast_force, ray_decay) {
                return -2;
            }
            pointer_x += step_x;
            pointer_y += step_y;
            pointer_z += step_z;
            blast_force -= ray_decay;
        }
    }

    hit_count as i32
}
}

// ---------- SIMD Spatial Sweep-and-Prune Broadphase & Batch 3D Raycast / LOS Kernels (ABI v11) ----------

struct SpatialScratch {
    order: Vec<u32>,
    pairs: Vec<(u32, u32)>,
}

impl SpatialScratch {
    const fn new() -> Self {
        Self {
            order: Vec::new(),
            pairs: Vec::new(),
        }
    }
}

thread_local! {
    static SPATIAL_SCRATCH: RefCell<SpatialScratch> = const { RefCell::new(SpatialScratch::new()) };
}

/// Strict `AxisAlignedBB.intersectsWith` parity (`maxX > other.minX && minX < other.maxX ...`, strict `<`/`>`).
/// Note: when `eps != 0.0`, matches `intersectsWith(bb, epsilon)` (`other.maxX - minX > eps && maxX - other.minX > eps`).
#[inline(always)]
fn boxes_intersect_eps(a: &[f64; 6], b: &[f64; 6], eps: f64) -> bool {
    if eps == 0.0 {
        b[3] > a[0] && b[0] < a[3] && b[4] > a[1] && b[1] < a[4] && b[5] > a[2] && b[2] < a[5]
    } else {
        b[3] - a[0] > eps
            && a[3] - b[0] > eps
            && b[4] - a[1] > eps
            && a[4] - b[1] > eps
            && b[5] - a[2] > eps
            && a[5] - b[2] > eps
    }
}

ffi_export! { -1;
/// Sweep-and-Prune O(N log N + K) broadphase entity-entity collision pair finder over `n` flat AABBs
/// (`bbs_ptr` = `6 * n` `f64`s `[minX, minY, minZ, maxX, maxY, maxZ]`).
///
/// Emits colliding `(i, j)` pairs with `0 <= i < j < n` sorted lexicographically by `(i, j)` into
/// `out_pairs_ptr` (`2 * max_pairs` `i32`s) so entity cramming / projectile collision iteration order
/// is 100% deterministic and identical to nested loops!
///
/// Returns number of pairs `>= 0`, `-1` on invalid arguments / non-finite box, or `-2` if `max_pairs` is exceeded.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_spatial_collide_pairs(
    bbs_ptr: *const f64,
    n: i32,
    eps: f64,
    out_pairs_ptr: *mut i32,
    max_pairs: i32,
) -> i32 {
    if n < 0 || max_pairs < 0 || !eps.is_finite() {
        return -1;
    }
    if n <= 1 {
        return 0;
    }
    if bbs_ptr.is_null() || (max_pairs > 0 && out_pairs_ptr.is_null()) {
        return -1;
    }
    let count = n as usize;
    let Some(count6) = count.checked_mul(6) else {
        return -1;
    };
    let bbs = unsafe { std::slice::from_raw_parts(bbs_ptr, count6) };
    let cap = max_pairs as usize;
    let out_pairs = if cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_pairs_ptr, cap.saturating_mul(2)) }
    };

    for i in 0..count {
        let base = i * 6;
        if !(bbs[base] + bbs[base + 1] + bbs[base + 2] + bbs[base + 3] + bbs[base + 4] + bbs[base + 5]).is_finite() {
            return -1;
        }
    }

    // Small N fast path: direct upper-triangle scan avoids sort overhead and naturally emits lexicographic (i, j).
    if count <= 24 {
        let mut found = 0usize;
        for i in 0..count {
            let bi = i * 6;
            let a = [bbs[bi], bbs[bi + 1], bbs[bi + 2], bbs[bi + 3], bbs[bi + 4], bbs[bi + 5]];
            for j in (i + 1)..count {
                let bj = j * 6;
                let b = [bbs[bj], bbs[bj + 1], bbs[bj + 2], bbs[bj + 3], bbs[bj + 4], bbs[bj + 5]];
                if boxes_intersect_eps(&a, &b, eps) {
                    if found >= cap {
                        return -2;
                    }
                    out_pairs[found * 2] = i as i32;
                    out_pairs[found * 2 + 1] = j as i32;
                    found += 1;
                }
            }
        }
        return found as i32;
    }

    SPATIAL_SCRATCH.with(|cell| {
        let mut sc = cell.borrow_mut();
        sc.order.clear();
        sc.order.extend(0..(count as u32));
        sc.order.sort_unstable_by(|&ia, &ib| {
            let xa = unsafe { *bbs.get_unchecked((ia as usize) * 6) };
            let xb = unsafe { *bbs.get_unchecked((ib as usize) * 6) };
            xa.total_cmp(&xb).then_with(|| ia.cmp(&ib))
        });

        sc.pairs.clear();
        let order_len = sc.order.len();
        for pos_a in 0..order_len {
            let ia = unsafe { *sc.order.get_unchecked(pos_a) } as usize;
            let ba = ia * 6;
            let a = [bbs[ba], bbs[ba + 1], bbs[ba + 2], bbs[ba + 3], bbs[ba + 4], bbs[ba + 5]];
            // Sweep along sorted minX: once `b.minX >= a.maxX - eps_stop`, no subsequent box can overlap `a`!
            for pos_b in (pos_a + 1)..order_len {
                let ib = unsafe { *sc.order.get_unchecked(pos_b) } as usize;
                let bb = ib * 6;
                let b_min_x = unsafe { *bbs.get_unchecked(bb) };
                if eps == 0.0 {
                    if b_min_x >= a[3] {
                        break;
                    }
                } else if a[3] - b_min_x <= eps {
                    break;
                }
                let b = [b_min_x, bbs[bb + 1], bbs[bb + 2], bbs[bb + 3], bbs[bb + 4], bbs[bb + 5]];
                if boxes_intersect_eps(&a, &b, eps) {
                    if sc.pairs.len() >= cap {
                        return -2;
                    }
                    let (lo, hi) = if ia < ib {
                        (ia as u32, ib as u32)
                    } else {
                        (ib as u32, ia as u32)
                    };
                    sc.pairs.push((lo, hi));
                }
            }
        }

        sc.pairs.sort_unstable();
        let total_found = sc.pairs.len();
        for (k, &(lo, hi)) in sc.pairs.iter().enumerate() {
            out_pairs[k * 2] = lo as i32;
            out_pairs[k * 2 + 1] = hi as i32;
        }
        if sc.order.capacity() > 16384 {
            sc.order = Vec::new();
        }
        if sc.pairs.capacity() > 32768 {
            sc.pairs = Vec::new();
        }
        total_found as i32
    })
}
}

ffi_export! { -1;
/// Filters `n` candidate AABBs (`cand_bbs_ptr`, `6 * n` `f64`s) against a single query box
/// `[q_min_x, q_min_y, q_min_z, q_max_x, q_max_y, q_max_z]`, writing matching candidate indices
/// `0..n-1` in ascending order into `out_indices_ptr[0..out_cap]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_filter_colliding_boxes(
    q_min_x: f64,
    q_min_y: f64,
    q_min_z: f64,
    q_max_x: f64,
    q_max_y: f64,
    q_max_z: f64,
    cand_bbs_ptr: *const f64,
    n: i32,
    eps: f64,
    out_indices_ptr: *mut i32,
    out_cap: i32,
) -> i32 {
    if n < 0 || out_cap < 0 || !eps.is_finite() {
        return -1;
    }
    if n == 0 {
        return 0;
    }
    if cand_bbs_ptr.is_null() || (out_cap > 0 && out_indices_ptr.is_null()) {
        return -1;
    }
    let q = [q_min_x, q_min_y, q_min_z, q_max_x, q_max_y, q_max_z];
    if !(q_min_x + q_min_y + q_min_z + q_max_x + q_max_y + q_max_z).is_finite() {
        return -1;
    }
    let count = n as usize;
    let Some(count6) = count.checked_mul(6) else {
        return -1;
    };
    let cands = unsafe { std::slice::from_raw_parts(cand_bbs_ptr, count6) };
    let cap = out_cap as usize;
    let out = if cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_indices_ptr, cap) }
    };

    let mut hits = 0usize;
    for i in 0..count {
        let base = i * 6;
        let b = [
            cands[base],
            cands[base + 1],
            cands[base + 2],
            cands[base + 3],
            cands[base + 4],
            cands[base + 5],
        ];
        if boxes_intersect_eps(&q, &b, eps) {
            if hits >= cap {
                return -2;
            }
            out[hits] = i as i32;
            hits += 1;
        }
    }
    hits as i32
}
}

/// Exact IEEE-754 3D Slabs segment-vs-AABB intersection (`0-ULP` match with `HitboxRule.intersects`).
#[inline(always)]
fn ray_intersects_aabb_slabs(
    start_x: f64,
    start_y: f64,
    start_z: f64,
    dir_x: f64,
    dir_y: f64,
    dir_z: f64,
    length: f64,
    eps: f64,
    min_x: f64,
    min_y: f64,
    min_z: f64,
    max_x: f64,
    max_y: f64,
    max_z: f64,
) -> bool {
    if !(length > 0.0) {
        return false;
    }
    let mut near = 0.0f64;
    let mut far = length;

    if dir_x.abs() < eps {
        if start_x < min_x || start_x > max_x {
            return false;
        }
    } else {
        let first = (min_x - start_x) / dir_x;
        let second = (max_x - start_x) / dir_x;
        let lo = if first < second { first } else { second };
        let hi = if first > second { first } else { second };
        if lo > near {
            near = lo;
        }
        if hi < far {
            far = hi;
        }
        if near > far {
            return false;
        }
    }

    if dir_y.abs() < eps {
        if start_y < min_y || start_y > max_y {
            return false;
        }
    } else {
        let first = (min_y - start_y) / dir_y;
        let second = (max_y - start_y) / dir_y;
        let lo = if first < second { first } else { second };
        let hi = if first > second { first } else { second };
        if lo > near {
            near = lo;
        }
        if hi < far {
            far = hi;
        }
        if near > far {
            return false;
        }
    }

    if dir_z.abs() < eps {
        return start_z >= min_z && start_z <= max_z;
    }
    let first = (min_z - start_z) / dir_z;
    let second = (max_z - start_z) / dir_z;
    let lo = if first < second { first } else { second };
    let hi = if first > second { first } else { second };
    if lo > near {
        near = lo;
    }
    if hi < far {
        far = hi;
    }
    near <= far
}

ffi_export! { -2;
/// Batch 3D Slabs ray-vs-AABB intersection tester (`0-ULP` parity with `HitboxRule.intersects` /
/// `PositionTrail.anyHitboxOnLine` and projectile hitbox queries).
///
/// - `boxes_ptr`: `6 * n` `f64`s (`[minX, minY, minZ, maxX, maxY, maxZ]` per box).
/// - When `stop_on_first != 0`: `out_hits_ptr` may be null; returns the 0-based index of the FIRST
///   intersected box (`0..n-1`), or `-1` if no box intersects (`-2` on invalid arguments).
/// - When `stop_on_first == 0`: writes all intersected indices into `out_hits_ptr[0..out_cap]` and
///   returns total hit count (`0..=n`), `-2` on invalid args, or `-3` if `out_cap` is exceeded.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_raycast_aabb_batch(
    start_x: f64,
    start_y: f64,
    start_z: f64,
    dir_x: f64,
    dir_y: f64,
    dir_z: f64,
    length: f64,
    eps: f64,
    boxes_ptr: *const f64,
    n: i32,
    stop_on_first: i32,
    out_hits_ptr: *mut i32,
    out_cap: i32,
) -> i32 {
    if n < 0 || !eps.is_finite() || eps < 0.0 {
        return -2;
    }
    if n == 0 || !(length > 0.0) {
        return if stop_on_first != 0 { -1 } else { 0 };
    }
    if boxes_ptr.is_null() {
        return -2;
    }
    if stop_on_first == 0 && (out_cap < 0 || (out_cap > 0 && out_hits_ptr.is_null())) {
        return -2;
    }

    let count = n as usize;
    let Some(count6) = count.checked_mul(6) else {
        return -2;
    };
    let boxes = unsafe { std::slice::from_raw_parts(boxes_ptr, count6) };

    if stop_on_first != 0 {
        for i in 0..count {
            let b = i * 6;
            if ray_intersects_aabb_slabs(
                start_x,
                start_y,
                start_z,
                dir_x,
                dir_y,
                dir_z,
                length,
                eps,
                boxes[b],
                boxes[b + 1],
                boxes[b + 2],
                boxes[b + 3],
                boxes[b + 4],
                boxes[b + 5],
            ) {
                return i as i32;
            }
        }
        return -1;
    }

    let cap = out_cap as usize;
    let out = if cap == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_hits_ptr, cap) }
    };
    let mut hits = 0usize;
    for i in 0..count {
        let b = i * 6;
        if ray_intersects_aabb_slabs(
            start_x,
            start_y,
            start_z,
            dir_x,
            dir_y,
            dir_z,
            length,
            eps,
            boxes[b],
            boxes[b + 1],
            boxes[b + 2],
            boxes[b + 3],
            boxes[b + 4],
            boxes[b + 5],
        ) {
            if hits >= cap {
                return -3;
            }
            out[hits] = i as i32;
            hits += 1;
        }
    }
    hits as i32
}
}

ffi_export! { -1;
/// Amanatides-Woo 3D voxel line-of-sight traversal over `WorldMirror` matching `WallRule.trace`
/// (`0-ULP` IEEE-754 stepping, excluding start and end voxel cells).
///
/// Return codes:
/// - `0`: `CLEAR` (no full-cube solid wall between start and end)
/// - `1`: `BLOCKED` (writes `[wallX, wallY, wallZ]` into `out_wall3_ptr` when non-null)
/// - `-1`: `FALLBACK_JAVA` (ray enters an unmirrored chunk or a `CELL_SPECIAL_FALLBACK` partial/custom block)
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_amanatides_woo_wall(
    world: *const WorldMirror,
    start_x: f64,
    start_y: f64,
    start_z: f64,
    end_x: f64,
    end_y: f64,
    end_z: f64,
    world_min_y: i32,
    world_max_y: i32,
    out_wall3_ptr: *mut i32,
) -> i32 {
    if world.is_null()
        || world_min_y > world_max_y
        || !(start_x + start_y + start_z + end_x + end_y + end_z).is_finite()
    {
        return -1;
    }

    let mut dir_x = end_x - start_x;
    let mut dir_y = end_y - start_y;
    let mut dir_z = end_z - start_z;
    let length = (dir_x * dir_x + dir_y * dir_y + dir_z * dir_z).sqrt();
    if length < 1.0e-9 {
        return 0;
    }
    dir_x /= length;
    dir_y /= length;
    dir_z /= length;

    let mut x = floor_d(start_x);
    let mut y = floor_d(start_y);
    let mut z = floor_d(start_z);
    let end_cx = floor_d(end_x);
    let end_cy = floor_d(end_y);
    let end_cz = floor_d(end_z);

    let step_x = if dir_x > 0.0 { 1 } else if dir_x < 0.0 { -1 } else { 0 };
    let step_y = if dir_y > 0.0 { 1 } else if dir_y < 0.0 { -1 } else { 0 };
    let step_z = if dir_z > 0.0 { 1 } else if dir_z < 0.0 { -1 } else { 0 };

    #[inline(always)]
    fn boundary(start: f64, dir: f64, cell: i32, step: i32) -> f64 {
        if step == 0 {
            f64::INFINITY
        } else {
            let edge = if step > 0 { (cell as f64) + 1.0 } else { cell as f64 };
            (edge - start) / dir
        }
    }

    let mut max_x = boundary(start_x, dir_x, x, step_x);
    let mut max_y = boundary(start_y, dir_y, y, step_y);
    let mut max_z = boundary(start_z, dir_z, z, step_z);
    let delta_x = if step_x == 0 { f64::INFINITY } else { (1.0 / dir_x).abs() };
    let delta_y = if step_y == 0 { f64::INFINITY } else { (1.0 / dir_y).abs() };
    let delta_z = if step_z == 0 { f64::INFINITY } else { (1.0 / dir_z).abs() };

    let budget = (end_cx - x)
        .saturating_abs()
        .saturating_add((end_cy - y).saturating_abs())
        .saturating_add((end_cz - z).saturating_abs())
        .saturating_add(3);
    if budget > 4096 {
        return -1;
    }

    let w = unsafe { &*world };
    let mut sc = ChunkCache::new(w);

    for _ in 0..budget {
        let travelled;
        if max_x < max_y && max_x < max_z {
            travelled = max_x;
            x += step_x;
            max_x += delta_x;
        } else if max_y < max_z {
            travelled = max_y;
            y += step_y;
            max_y += delta_y;
        } else {
            travelled = max_z;
            z += step_z;
            max_z += delta_z;
        }
        if travelled >= length || (x == end_cx && y == end_cy && z == end_cz) {
            return 0;
        }
        if y < world_min_y || y > world_max_y {
            continue;
        }
        let c = sc.cell(x, y, z);
        if c == CELL_SPECIAL_FALLBACK {
            return -1;
        }
        if is_solid_full(c) {
            if !out_wall3_ptr.is_null() {
                let out_wall = unsafe { std::slice::from_raw_parts_mut(out_wall3_ptr, 3) };
                out_wall[0] = x;
                out_wall[1] = y;
                out_wall[2] = z;
            }
            return 1;
        }
    }
    0
}
}

// ---------- ABI v12: Liquid Flow Optimal Directions + Inventory Slot Matcher ----------

const LIQUID_CAN_FLOW_DOWN: i8 = 1;
const LIQUID_BLOCKED: i8 = -1;

fn calc_liquid_flow_cost(
    status121: &[i8; 121],
    bx: i32,
    bz: i32,
    acc_cost: i32,
    max_cost: i32,
    origin_opposite: i32,
    last_opposite: i32,
) -> i32 {
    let mut cost = 1000i32;
    for j in 0..4i32 {
        if j == origin_opposite || j == last_opposite {
            continue;
        }
        let (nx, nz) = match j {
            0 => (bx - 1, bz),
            1 => (bx + 1, bz),
            2 => (bx, bz - 1),
            _ => (bx, bz + 1),
        };
        let cell_idx = ((nx + 5) as usize) * 11 + ((nz + 5) as usize);
        let st = status121[cell_idx];
        if st == LIQUID_BLOCKED {
            continue;
        } else if st == LIQUID_CAN_FLOW_DOWN {
            return acc_cost;
        }
        if acc_cost >= max_cost {
            continue;
        }
        let real_cost = calc_liquid_flow_cost(
            status121,
            nx,
            nz,
            acc_cost + 1,
            max_cost,
            origin_opposite,
            j ^ 1,
        );
        if real_cost < cost {
            cost = real_cost;
        }
    }
    cost
}

ffi_export! { -1;
/// Solves `BlockLiquid.getOptimalFlowDirections` over a pre-classified `11x11` diamond status grid
/// (`status[(dx + 5) * 11 + (dz + 5)]`: `1 = CAN_FLOW_DOWN`, `0 = CAN_FLOW`, `-1 = BLOCKED`)
/// for `0 <= max_cost <= 4`.
///
/// Returns the 4-bit optimal direction mask (`0..=15`) or `-1` on invalid arguments.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_liquid_flow_directions(
    status121_ptr: *const i8,
    max_cost: i32,
    skip_all_blocked: i32,
) -> i32 {
    if status121_ptr.is_null() || !(0..=4).contains(&max_cost) {
        return -1;
    }
    let status = unsafe { &*(status121_ptr as *const [i8; 121]) };
    let mut cur_max_cost = max_cost;
    let mut min_cost = i32::MAX;
    let mut directions = 0i32;
    let mut open_mask = 0i32;

    for j in 0..4i32 {
        let mut flow_cost = 1000i32;
        let (nx, nz) = match j {
            0 => (-1, 0),
            1 => (1, 0),
            2 => (0, -1),
            _ => (0, 1),
        };
        let cell_idx = ((nx + 5) as usize) * 11 + ((nz + 5) as usize);
        let st = status[cell_idx];
        if st != LIQUID_BLOCKED {
            open_mask |= 1 << j;
            if st == LIQUID_CAN_FLOW_DOWN {
                flow_cost = 0;
                cur_max_cost = 0;
            } else if cur_max_cost > 0 {
                flow_cost = calc_liquid_flow_cost(status, nx, nz, 1, cur_max_cost, j ^ 1, j ^ 1);
                if flow_cost < cur_max_cost {
                    cur_max_cost = flow_cost;
                }
            }
        }
        if flow_cost < min_cost {
            min_cost = flow_cost;
            directions = 1 << j;
        } else if flow_cost == min_cost {
            directions |= 1 << j;
        }
    }

    if skip_all_blocked != 0 && open_mask == 0 {
        0
    } else {
        directions
    }
}
}

ffi_export! { u64::MAX;
/// Computes a 64-bit bitmask of candidate non-empty source slots (`0 <= s < src_len <= 64`) that
/// can push at least 1 item into `dst_slots64_ptr[0..dst_len]` (`1 <= dst_len <= 64`).
///
/// Packed `u64` slot descriptor layout:
/// - `0`: empty slot (`Item.AIR` or `count <= 0`)
/// - bits `0..47`: `(item_key32) | (nbt_hash16 << 32)` (`SIGNATURE_MASK = 0x0000_FFFF_FFFF_FFFF`)
/// - bits `48..55`: `count` (`u8`)
/// - bits `56..63`: `max_stack` (`u8`)
///
/// Returns candidate source slot bitmask (`u64` as `i64`; note bit 63 may be set when `src_len == 64`).
/// When arguments are invalid (`src_len <= 0 || src_len > 64 || dst_len <= 0 || dst_len > 64`), returns `0`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_sim_match_inventory_slots(
    src_slots64_ptr: *const u64,
    src_len: i32,
    dst_slots64_ptr: *const u64,
    dst_len: i32,
) -> u64 {
    if src_slots64_ptr.is_null()
        || dst_slots64_ptr.is_null()
        || !(1..=64).contains(&src_len)
        || !(1..=64).contains(&dst_len)
    {
        return 0;
    }
    const SIG_MASK: u64 = 0x0000_FFFF_FFFF_FFFF;
    let src = unsafe { std::slice::from_raw_parts(src_slots64_ptr, src_len as usize) };
    let dst = unsafe { std::slice::from_raw_parts(dst_slots64_ptr, dst_len as usize) };

    let mut dst_has_empty = false;
    let mut partial_sigs = [0u64; 64];
    let mut partial_len = 0usize;

    for &d in dst {
        if d == 0 {
            dst_has_empty = true;
            break;
        }
        let count = (d >> 48) & 0xFF;
        let max_stack = (d >> 56) & 0xFF;
        if count < max_stack {
            partial_sigs[partial_len] = d & SIG_MASK;
            partial_len += 1;
        }
    }

    if dst_has_empty {
        let mut mask = 0u64;
        for (idx, &s) in src.iter().enumerate() {
            if s != 0 {
                mask |= 1u64 << idx;
            }
        }
        return mask;
    }
    if partial_len == 0 {
        return 0;
    }

    let p_sigs = &partial_sigs[..partial_len];
    let mut mask = 0u64;
    for (idx, &s) in src.iter().enumerate() {
        if s == 0 {
            continue;
        }
        let s_sig = s & SIG_MASK;
        for &d_sig in p_sigs {
            if s_sig == d_sig {
                mask |= 1u64 << idx;
                break;
            }
        }
    }
    mask
}
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::Cell;

    // Exercise both paths through the same FFI entry point without affecting parallel tests.
    thread_local! {
        pub(super) static FORCE_CUBE_SCAN: Cell<bool> = const { Cell::new(false) };
        pub(super) static GROUNDED_HIT: Cell<bool> = const { Cell::new(false) };
    }

    #[test]
    fn grounded_aabb_matches_cube_scan_bit_for_bit() {
        fn check(world: &WorldMirror, bb: [f64; 6], delta: [f64; 3], rc: i32, grounded: bool) {
            for y_first in [true, false] {
                let clip = |force_scan| {
                    let mut bounds = bb;
                    let mut out = [11.0, 12.0, 13.0];
                    FORCE_CUBE_SCAN.set(force_scan);
                    GROUNDED_HIT.set(false);
                    let code = unsafe {
                        nukkit_sim_clip_aabb(
                            world, bounds.as_mut_ptr(), delta[0], delta[1], delta[2],
                            i32::from(y_first), -64, 319, out.as_mut_ptr(),
                        )
                    };
                    FORCE_CUBE_SCAN.set(false);
                    assert_eq!(GROUNDED_HIT.get(), grounded && !force_scan,
                        "shortcut: {bb:?} {delta:?} y_first={y_first} force_scan={force_scan}");
                    (code, out.map(f64::to_bits), bounds.map(f64::to_bits))
                };
                let scan = clip(true);
                assert_eq!(scan.0, rc, "{bb:?} {delta:?} y_first={y_first}");
                assert_eq!(clip(false), scan, "{bb:?} {delta:?} y_first={y_first}");
            }
        }

        // Two bits per cell give one word per X/Z column. Use the real unpacker for both masks.
        fn dense_floor(sy: i32, floor: u8, edit: Option<(usize, usize, usize, u8)>) -> WorldMirror {
            let mut world = WorldMirror::new(4);
            let mut words = [1u32 << (2 * 7); 256];
            let mut palette = [CELL_AIR, floor, CELL_AIR];
            if let Some((x, y, z, cell)) = edit {
                let word = &mut words[x * 16 + z];
                *word = (*word & !(3 << (2 * y))) | (2 << (2 * y));
                palette[2] = cell;
            }
            for cx in -1..=0 {
                for cz in -1..=0 {
                    let col = world.get_or_create_column(cx, cz, sy);
                    unpack_packed_into_column(col, sy, &words, 2, 16, &palette);
                }
            }
            world
        }

        for floor in [CELL_SOLID_STD, CELL_SOLID_ICE, CELL_SOLID_BLUE_ICE] {
            for sy in [-1, 0, 1] {
                let mut world = WorldMirror::new(1);
                world.upsert_section(0, 0, sy - 1, SectionStorage::Singleton(floor));
                world.upsert_section(0, 0, sy, SectionStorage::Singleton(CELL_AIR));
                let y = if sy == 0 { -0.0 } else { (sy * 16) as f64 };
                let bb = [-0.0, y, -0.0, 1.0, y + 1.8, 1.0];
                for dx in [-0.0, 0.0, 0.125] {
                    for dz in [-0.0, 0.0, 0.25] {
                        check(&world, bb, [dx, -0.08, dz], 0, true);
                    }
                }
            }

            let world = dense_floor(-1, floor, None);
            let bb = [-5.875, -8.0, -3.75, -5.25, -6.2, -3.125];
            for dx in [-0.25, -0.0, 0.0, 0.5] {
                for dz in [-0.5, -0.0, 0.0, 0.25] {
                    for dy in [-1.0, -0.08, -0.0, 0.0, 0.125, -5.0] {
                        check(&world, bb, [dx, dy, dz], 0, dy == -1.0 || dy == -0.08);
                    }
                }
            }
        }

        let world = dense_floor(0, CELL_SOLID_STD, None);
        let bb = [2.25, 8.0, 4.25, 2.75, 9.8, 4.75];
        let step = [1.0, -0.25, 1.0];
        check(&world, bb, step, 0, true);
        check(&world, bb, [1.5, -0.25, 1.0], 0, false); // Three columns.
        for y in [8.0f64.next_down(), 8.0f64.next_up()] {
            let mut near = bb;
            near[1] = y;
            check(&world, near, step, 0, false);
        }
        for axis in 0..3 {
            let mut flat = bb;
            flat[axis + 3] = flat[axis];
            check(&world, flat, step, 0, false);
        }

        // Cross X, Z or both chunk boundaries, including exact contact at zero.
        for (x, z) in [(-0.75, 2.25), (2.25, -0.75), (-0.75, -0.75)] {
            let edge = [x, 8.0, z, x + 0.5, 9.8, z + 0.5];
            check(&world, edge, [0.25, -0.25, 0.25], 0, false);
            check(&world, edge, step, 0, false);
        }

        // The diagonal step ends over the opposite corner. YXZ and XZY need different support.
        let faces = [2.0, 8.0, 4.0, 3.0, 9.0, 5.0];
        for x in 2..=3 {
            for z in 4..=5 {
                for cell in [CELL_AIR, CELL_PASSABLE_DRY, CELL_SPECIAL_FALLBACK] {
                    let gap = dense_floor(0, CELL_SOLID_STD, Some((x, 7, z, cell)));
                    let rc = i32::from(cell == CELL_SPECIAL_FALLBACK);
                    check(&gap, bb, step, rc, false);
                    check(&gap, faces, [-0.0, -0.25, 0.0], rc, false);
                }
            }
        }

        // Slabs, stairs, liquids and non-cubic walls share the mirror's special class.
        for cell in [CELL_SOLID_STD, CELL_SPECIAL_FALLBACK, CELL_PASSABLE_DRY] {
            let wall = dense_floor(0, CELL_SOLID_STD, Some((3, 8, 4, cell)));
            let rc = i32::from(cell == CELL_SPECIAL_FALLBACK);
            check(&wall, bb, step, rc, cell == CELL_PASSABLE_DRY);
            check(&wall, faces, [0.0, -0.25, -0.0], rc, cell == CELL_PASSABLE_DRY);
        }
    }

    fn build_flat_arena_world() -> *mut WorldMirror {
        let w = nukkit_sim_world_create();
        for cx in -1..=3 {
            for cz in -1..=3 {
                unsafe { nukkit_sim_world_sync_singleton(w, cx, cz, 3, 1, CELL_SOLID_STD) };
                let mut words = vec![0u32; 512];
                let pal = [CELL_AIR, CELL_SOLID_STD];
                for lx in 0..16 {
                    for lz in 0..16 {
                        let wx = cx * 16 + lx;
                        let wz = cz * 16 + lz;
                        let wall = wx == 0 || wz == 0 || wx == 47 || wz == 47;
                        if wall {
                            for ly in 0..4 {
                                let cell = ((lx as usize) << 8) | ((lz as usize) << 4) | ly;
                                words[cell / 8] |= 1u32 << ((cell % 8) * 4);
                            }
                        }
                    }
                }
                unsafe {
                    nukkit_sim_world_sync_packed(
                        w, cx, cz, 4, 1,
                        words.as_ptr(), words.len() as i32, 4, 1,
                        pal.as_ptr(), pal.len() as i32,
                    );
                    for sy in 5..=19 {
                        nukkit_sim_world_sync_singleton(w, cx, cz, sy, 1, CELL_AIR);
                    }
                    nukkit_sim_world_finalize_chunk(w, cx, cz);
                }
            }
        }
        w
    }

    #[test]
    fn batch_walker_step_and_wall_clip_and_astar() {
        let w = build_flat_arena_world();
        let mut bb = [45.4, 64.0, 1.5, 46.0, 65.8, 2.1];
        let mut deltas = [0.0f64; 3];
        let rc = unsafe { nukkit_sim_clip_aabb(w, bb.as_mut_ptr(), 1.35, -0.3, -1.05, 0, -64, 319, deltas.as_mut_ptr()) };
        assert_eq!(rc, 0);
        assert_eq!(deltas[0], 1.0);
        assert_eq!(deltas[1], 0.0);
        assert_eq!(deltas[2], -0.5);

        // Batch step of 256 walkers including expired wander targets (OUT_TARGET_CHANGED!) and 128 players
        let n = 256usize;
        let mut pos = vec![0.0; n * 3];
        let mut mot = vec![0.0; n * 3];
        let mut bbs = vec![0.0; n * 6];
        let mut targets = vec![0.0; n * 3];
        let mut params = vec![0.0; n * 5];
        let mut yaws = vec![0.0; n];
        let mut stay_move = vec![0i32; n * 2];
        let mut in_flags = vec![0u32; n];
        let mut out_flags = vec![0u32; n];
        for i in 0..n {
            let x = 5.5 + (i % 16) as f64 * 2.0;
            let z = 5.5 + (i / 16) as f64 * 2.0;
            pos[i * 3] = x;
            pos[i * 3 + 1] = 64.0;
            pos[i * 3 + 2] = z;
            bbs[i * 6..i * 6 + 6].copy_from_slice(&[x - 0.3, 64.0, z - 0.3, x + 0.3, 65.95, z + 0.3]);
            targets[i * 3] = x + 6.0;
            targets[i * 3 + 1] = 64.0;
            targets[i * 3 + 2] = z + 3.0;
            params[i * 5..i * 5 + 5].copy_from_slice(&[1.1, 0.02, 0.08, 0.36, 1.075]);
            stay_move[i * 2] = 0;
            stay_move[i * 2 + 1] = if i % 4 == 0 { 0 } else { 100 };
            in_flags[i] = IN_ON_GROUND | IN_HAS_TARGET | IN_CAN_ROTATE | IN_MOB_AI_ENABLED | IN_LOOKUP_FOR_TARGET | IN_TARGETS_ONLY_PLAYERS;
        }
        let mut players = Vec::with_capacity(128 * 3);
        let mut pflags = Vec::with_capacity(128);
        for p in 0..128 {
            players.push(24.0 + (p % 16) as f64);
            players.push(64.0);
            players.push(24.0 + (p / 16) as f64);
            pflags.push(0); // creative/spectator so not hostile-targetable
        }
        let committed = unsafe {
            nukkit_sim_step_walkers_batch(
                w, 0, n as i32,
                pos.as_mut_ptr(), mot.as_mut_ptr(), bbs.as_mut_ptr(),
                targets.as_mut_ptr(), params.as_ptr(), yaws.as_mut_ptr(),
                stay_move.as_mut_ptr(), in_flags.as_ptr(), out_flags.as_mut_ptr(),
                players.as_ptr(), pflags.as_ptr(), 128,
                6400.0, -64, 319, 1234567,
            )
        };
        assert_eq!(committed, n as i32, "all 256 walkers should commit cleanly in Rust without Java fallback");
        let target_updates = out_flags.iter().filter(|&&f| (f & OUT_TARGET_CHANGED) != 0).count();
        assert!(target_updates >= 64, "expected >=64 in-Rust wander target picks, got {target_updates}");

        // Verify roof shade fast-path vs exposed sky
        unsafe { nukkit_sim_world_sync_singleton(w, 1, 1, 6, 2, CELL_SOLID_STD) };
        unsafe { nukkit_sim_world_finalize_chunk(w, 1, 1) };
        let mirror_ref = unsafe { &*w };
        let col_shaded = mirror_ref.get_column(1, 1).unwrap();
        assert!(col_shaded.is_shaded_from_sky(5, 64, 5, 319));
        let col_open = mirror_ref.get_column(2, 2).unwrap();
        assert!(!col_open.is_shaded_from_sky(5, 64, 5, 319));

        // A* pathfinding around obstacle wall
        let mut path = vec![0i32; 128 * 3];
        let plen = unsafe { nukkit_sim_astar_walker(w, 5, 64, 5, 20, 64, 15, 256, path.as_mut_ptr(), 128) };
        assert!(plen > 0, "A* should find path, got {plen}");

        // Exact OpenJDK Math.round(double) parity edge cases
        assert_eq!(java_round_f64(-1.5), -1);
        assert_eq!(java_round_f64(-0.5), 0);
        assert_eq!(java_round_f64(0.5), 1);
        assert_eq!(java_round_f64(0.49999999999999994), 0);
        assert_eq!(java_round_f64(f64::NAN), 0);
        assert_eq!(java_round_f64(-2.5), -2);
        assert_eq!(java_round_f64(2.5), 3);

        unsafe { nukkit_sim_world_destroy(w) };
    }

    #[test]
    fn dense_reuse_and_u128_column_cache_parity() {
        let w = nukkit_sim_world_create();
        // Truncated pow2 words (only 10 words instead of 512 for 4-bit) must fail cleanly with -1
        let short_words = [0u32; 10];
        let pal4 = [CELL_AIR, CELL_SOLID_STD, CELL_PASSABLE_DRY, CELL_SPECIAL_FALLBACK];
        let bad_rc = unsafe {
            nukkit_sim_world_sync_packed(w, 0, 0, 4, 1, short_words.as_ptr(), 10, 4, 1, pal4.as_ptr(), 4)
        };
        assert_eq!(bad_rc, -1);

        // Populate a 4-bit dense section with distinct column archetypes:
        // col (0,0): pure AIR
        // col (1,0): SOLID at ly=3, PASSABLE_DRY (tall grass) at ly=5 -> shaded up to 64+3=67, surface_state=0 (dry)
        // col (2,0): SOLID at ly=3, SPECIAL (water) at ly=6 -> NOT shaded (special above solid), surface_state=1
        // col (3,0): SOLID at ly=15 -> shaded up to 79, surface_state=0
        let mut words = vec![0u32; 512];
        let set_cell = |words: &mut [u32], lx: usize, ly: usize, lz: usize, val: u32| {
            let cell = (lx << 8) | (lz << 4) | ly;
            let wi = cell / 8;
            let sh = (cell % 8) * 4;
            words[wi] = (words[wi] & !(0xFu32 << sh)) | (val << sh);
        };
        set_cell(&mut words, 1, 3, 0, 1); // SOLID
        set_cell(&mut words, 1, 5, 0, 2); // PASSABLE_DRY above solid
        set_cell(&mut words, 2, 3, 0, 1); // SOLID
        set_cell(&mut words, 2, 6, 0, 3); // SPECIAL above solid
        set_cell(&mut words, 3, 15, 0, 1); // SOLID at top of section

        unsafe {
            assert_eq!(nukkit_sim_world_sync_packed(w, 0, 0, 4, 1, words.as_ptr(), 512, 4, 1, pal4.as_ptr(), 4), 0);
            for sy in 5..=19 {
                assert_eq!(nukkit_sim_world_sync_singleton(w, 0, 0, sy, 1, CELL_AIR), 0);
            }
            nukkit_sim_world_finalize_chunk(w, 0, 0);
        }
        let col = unsafe { (&*w).get_column(0, 0).unwrap() };
        assert!(!col.is_shaded_from_sky(0, 64, 0, 319));
        assert_eq!(col.surface_state[0], 0);
        assert!(col.is_shaded_from_sky(1, 67, 0, 319));
        assert!(!col.is_shaded_from_sky(1, 68, 0, 319));
        assert_eq!(col.surface_state[1 << 4], 0);
        assert!(!col.is_shaded_from_sky(2, 64, 0, 319));
        assert_eq!(col.surface_state[2 << 4], 1);
        assert!(col.is_shaded_from_sky(3, 79, 0, 319));
        assert_eq!(col.surface_state[3 << 4], 0);

        // Re-sync in-place (reusing existing Box<DenseSection>): clear SPECIAL at (2,6,0) -> now shaded!
        let ptr_before = match &col.sections[0] {
            SectionStorage::Dense(b) => b.as_ref() as *const DenseSection,
            _ => panic!("expected Dense"),
        };
        set_cell(&mut words, 2, 6, 0, 0);
        unsafe {
            assert_eq!(nukkit_sim_world_sync_packed(w, 0, 0, 4, 2, words.as_ptr(), 512, 4, 1, pal4.as_ptr(), 4), 0);
            nukkit_sim_world_finalize_chunk(w, 0, 0);
        }
        let col2 = unsafe { (&*w).get_column(0, 0).unwrap() };
        let ptr_after = match &col2.sections[0] {
            SectionStorage::Dense(b) => b.as_ref() as *const DenseSection,
            _ => panic!("expected Dense"),
        };
        assert_eq!(ptr_before, ptr_after, "DenseSection allocation must be reused in place");
        assert!(col2.is_shaded_from_sky(2, 67, 0, 319));
        assert_eq!(col2.surface_state[2 << 4], 0);

        unsafe { nukkit_sim_world_destroy(w) };
    }

    #[test]
    fn explosion_rays_height_boundaries_unloaded_stop_and_numerical_refusal() {
        let mut dense_res = vec![f64::NEG_INFINITY; EXPLOSION_DENSE_VOL];
        let mut hit_stamp = vec![0i32; EXPLOSION_DENSE_VOL];
        let ray_forces = vec![6.0f64; EXPLOSION_RAY_COUNT];
        let mut out_hits = vec![0i32; 4096];

        // 1. Source above maxBlockY (y = 320.0, origin_y = 305) hitting planks (res = 15.0) at (1, 319, 0)
        let origin_x = 0 - 15;
        let origin_y = 320 - 15;
        let origin_z = 0 - 15;
        let target_idx = (((1 - origin_x) as usize) << 10)
            | (((0 - origin_z) as usize) << 5)
            | ((319 - origin_y) as usize);
        dense_res[target_idx] = 15.0; // planks resistance = 15.0 -> penalty (15/5 + 0.3)*0.3 = 0.99 < 6.0

        let hits = unsafe {
            nukkit_sim_explosion_rays(
                0.5, 320.0, 0.5, 0.225, -64, 319,
                origin_x, origin_y, origin_z, 1,
                dense_res.as_ptr(), hit_stamp.as_mut_ptr(),
                ray_forces.as_ptr(), out_hits.as_mut_ptr(), out_hits.len() as i32,
            )
        };
        assert_eq!(hits, 1);
        assert_eq!(out_hits[0], target_idx as i32);

        // 2. Source far above maxBlockY (y = 400.0) expires force during emptyHeightRaySteps -> 0 hits
        let hits_far = unsafe {
            nukkit_sim_explosion_rays(
                0.5, 400.0, 0.5, 0.225, -64, 319,
                origin_x, 400 - 15, origin_z, 2,
                dense_res.as_ptr(), hit_stamp.as_mut_ptr(),
                ray_forces.as_ptr(), out_hits.as_mut_ptr(), out_hits.len() as i32,
            )
        };
        assert_eq!(hits_far, 0);

        // 3. Negative resistance triggers hasSafeRayForce numerical refusal (-2)
        dense_res[target_idx] = -50.0;
        let refusal = unsafe {
            nukkit_sim_explosion_rays(
                0.5, 320.0, 0.5, 0.225, -64, 319,
                origin_x, origin_y, origin_z, 3,
                dense_res.as_ptr(), hit_stamp.as_mut_ptr(),
                ray_forces.as_ptr(), out_hits.as_mut_ptr(), out_hits.len() as i32,
            )
        };
        assert_eq!(refusal, -2);
    }

    #[test]
    fn walker_v3_player_chase_baby_zombie_head_look_and_range_fallbacks() {
        let w = build_flat_arena_world();
        // Carve a 3-block deep trench at x=10, z=11 (y=61..63 -> AIR) directly in the post-turn South
        // facing probe (`cur_yaw = -30.0 -> horizontal_facing_offset = (0, +1)` from `that=(10, 10)` -> `(10, 11)`).
        // Non-chasing walker must stop with `stay_time = 9`, whereas chasing walker skips cliff check (`stay_time = 0`)!
        let mut trench_words = vec![0xFFFF_FFFFu32; 128]; // all 1 = CELL_SOLID_STD in sy=3 (y=48..63)
        for ly in 13..=15usize {
            let c = (10usize << 8) | (11usize << 4) | ly;
            trench_words[c >> 5] &= !(1u32 << (c & 31));
        }
        let pal_std = [CELL_AIR, CELL_SOLID_STD];
        unsafe {
            assert_eq!(nukkit_sim_world_sync_packed(w, 0, 0, 3, 2, trench_words.as_ptr(), 128, 1, 1, pal_std.as_ptr(), 2), 0);
            nukkit_sim_world_finalize_chunk(w, 0, 0);
        }

        // 8 walkers in one v3 batch:
        // 0: Adult Zombie chasing player at (15.5, 66.0, 14.5) via waypoint (15.5, 64.0, 10.5) past trench (10, 11) -> stay_time=0!
        // 1: Baby Zombie (ARCH_ZOMBIE_BABY=16, speed=1.6, scale=0.5 AABB) on same path -> moves faster than adult!
        // 2: Adult Zombie within melee pre-move guard (dist_sq = 1.96 <= 2.25) -> OUT_FALLBACK_JAVA without mutating pos/yaw
        // 3: Creeper (ARCH_CREEPER=14) at dist=5.5 (dist_sq = 30.25 > 20.25) -> fast commits!
        // 4: Creeper at dist=4.1 (dist_sq = 16.81 <= 20.25) -> OUT_FALLBACK_JAVA for fuse swell!
        // 5: Negative control non-chasing Zombie at (10.8, 64.0, 10.5) -> hits cliff trench at (10, 11) and gets stay_time=9!
        // 6: Antipodal FastMath yaw boundary (pos=(2.5,64,2.5), tgt=(8.5,64,7.5), yaw=129.8055710922652) -> exact 99.80557109226521!
        // 7: Vertical kill limit (motionY = -11.0 < -10.0) -> OUT_FALLBACK_JAVA without moving!
        let n = 8usize;
        let mut pos = vec![
            10.8, 64.0, 10.5,
            10.8, 64.0, 10.5,
            10.0, 64.0, 10.0,
            10.0, 64.0, 10.0,
            10.0, 64.0, 10.0,
            10.8, 64.0, 10.5,
            2.5, 64.0, 2.5,
            5.5, 80.0, 5.5,
        ];
        let mut mot = vec![0.0; n * 3];
        mot[7 * 3 + 1] = -11.0;
        let mut bbs = vec![
            10.5, 64.0, 10.2, 11.1, 65.95, 10.8,       // 0: adult zombie 0.6 x 1.95
            10.65, 64.0, 10.35, 10.95, 64.975, 10.65,  // 1: baby zombie 0.3 x 0.975 (scale=0.5)
            9.7, 64.0, 9.7, 10.3, 65.95, 10.3,         // 2
            9.7, 64.0, 9.7, 10.3, 65.7, 10.3,          // 3
            9.7, 64.0, 9.7, 10.3, 65.7, 10.3,          // 4
            10.5, 64.0, 10.2, 11.1, 65.95, 10.8,       // 5: non-chasing control
            2.2, 64.0, 2.2, 2.8, 65.95, 2.8,           // 6: antipodal FastMath test
            5.2, 80.0, 5.2, 5.8, 81.95, 5.8,           // 7: |dy| > 10 fallback test
        ];
        let mut targets = vec![
            15.5, 64.0, 10.5,
            15.5, 64.0, 10.5,
            11.4, 64.0, 10.0,
            15.5, 64.0, 10.0,
            14.1, 64.0, 10.0,
            15.5, 64.0, 10.5,
            8.5, 64.0, 7.5,
            8.5, 80.0, 5.5,
        ];
        let follow_pos = vec![
            15.5, 66.0, 14.5,
            15.5, 66.0, 14.5,
            11.4, 64.0, 10.0,
            15.5, 64.0, 10.0,
            14.1, 64.0, 10.0,
            0.0, 0.0, 0.0,
            8.5, 64.0, 7.5,
            8.5, 80.0, 5.5,
        ];
        let mut yaws = vec![0.0; n * 3];
        yaws[6 * 3] = 129.8055710922652;
        let mut stay_move = vec![0i32, 50, 0, 50, 0, 50, 0, 50, 0, 50, 0, 50, 0, 50, 0, 50];
        let base_no_chase = IN_ON_GROUND | IN_HAS_TARGET | IN_CAN_ROTATE | IN_MOB_AI_ENABLED | IN_IS_HOSTILE_MOB;
        let base_chase = base_no_chase | IN_HAS_FOLLOW_TARGET;
        let in_flags = vec![
            base_chase | ((0u32) << ARCH_SHIFT),
            base_chase | ((ARCH_ZOMBIE_BABY as u32) << ARCH_SHIFT),
            base_chase | ((0u32) << ARCH_SHIFT),
            base_chase | ((ARCH_CREEPER as u32) << ARCH_SHIFT),
            base_chase | ((ARCH_CREEPER as u32) << ARCH_SHIFT),
            base_no_chase | ((0u32) << ARCH_SHIFT),
            base_chase | ((0u32) << ARCH_SHIFT),
            (base_no_chase & !IN_ON_GROUND) | ((0u32) << ARCH_SHIFT),
        ];
        let mut out_flags = vec![0u32; n];
        let players = [15.5f64, 66.0, 14.5];
        let pflags = [PF_TARGETABLE_HOSTILE];

        let committed = unsafe {
            nukkit_sim_step_walkers_batch_v3(
                w, 0, n as i32,
                pos.as_mut_ptr(), mot.as_mut_ptr(), bbs.as_mut_ptr(),
                targets.as_mut_ptr(), follow_pos.as_ptr(), yaws.as_mut_ptr(),
                stay_move.as_mut_ptr(), in_flags.as_ptr(), out_flags.as_mut_ptr(),
                players.as_ptr(), pflags.as_ptr(), 1, 99,
                6400.0, -64, 319, 42,
            )
        };
        assert_eq!(committed, 5, "walkers 0, 1, 3, 5, 6 commit; walkers 2, 4, 7 fall back");
        assert_ne!(out_flags[0] & OUT_FAST_COMMIT, 0);
        assert_ne!(out_flags[0] & OUT_FOLLOW_HEAD_LOOK, 0);
        assert_eq!(stay_move[0], 0, "chasing mob must skip cliff stay_time=10");
        assert_eq!(stay_move[5 * 2], 9, "non-chasing control mob must stop at trench (10,11) with stay_time=9");
        assert_eq!(yaws[0], -30.0);
        assert!((yaws[1] - (-49.635)).abs() < 0.05, "unexpected headYaw={}", yaws[1]);
        assert!(yaws[2] < 0.0, "expected negative upward look pitch, got {}", yaws[2]);
        assert_eq!(yaws[6 * 3].to_bits(), 99.80557109226521f64.to_bits(), "FastMath antipodal yaw must match Java bit-for-bit");
        assert_eq!(out_flags[7], OUT_FALLBACK_JAVA, "motionY=-11 must fall back to Java for BaseEntity.move kill()");
        assert_eq!(pos[7 * 3 + 1], 80.0);
        assert!(clamp_yaw_step(f64::INFINITY, 0.0).is_none());
        assert!(clamp_yaw_step(1.0e20, 0.0).is_none());

        // Baby zombie (speed 1.6) advances farther than adult zombie (speed 1.1)
        assert!(pos[3] - 10.8 > (pos[0] - 10.8) * 1.4, "baby dx={} vs adult dx={}", pos[3] - 10.8, pos[0] - 10.8);

        // Melee zombie (2) and fuse-range creeper (4) fell back without mutating pos
        assert_eq!(out_flags[2], OUT_FALLBACK_JAVA);
        assert_eq!(pos[6], 10.0);
        assert_ne!(out_flags[3] & OUT_FAST_COMMIT, 0);
        assert_eq!(out_flags[4], OUT_FALLBACK_JAVA);
        assert_eq!(pos[12], 10.0);

        unsafe { nukkit_sim_world_destroy(w) };
    }

    #[test]
    fn step_pickups_items_magnetic_xporbs_resting_unschedule_and_spider_climb() {
        let w = nukkit_sim_world_create();
        unsafe {
            // Flat floor at y=64 across chunks (0,0) and (1,0), plus a vertical wall at (12, 65..67, 10)
            for cx in 0..=1 {
                nukkit_sim_world_sync_singleton(w, cx, 0, 3, 1, CELL_SOLID_STD);
                for sy in 4..=6 {
                    nukkit_sim_world_sync_singleton(w, cx, 0, sy, 1, CELL_AIR);
                }
                nukkit_sim_world_finalize_chunk(w, cx, 0);
            }
            let mut cells = [CELL_AIR; 4096];
            // Solid floor at y=64 (sy=4, ly=0)? Wait: sy=3 is y=48..63, so y=63 is floor -> entities stand at y=64.0!
            // Put wall at x=12, z=10, y=64..66 (sy=4, ly=0..2) and hazard at x=3, z=3, y=64 (sy=4, ly=0)
            for ly in 0..=2usize {
                cells[(12 << 8) | (10 << 4) | ly] = CELL_SOLID_STD;
            }
            cells[(3 << 8) | (3 << 4)] = CELL_SPECIAL_FALLBACK;
            // Pack 8-bit words for sy=4 of chunk (0,0)
            let mut words = vec![0u32; 1024];
            let pal = [CELL_AIR, CELL_SOLID_STD, CELL_SPECIAL_FALLBACK];
            for idx in 0..4096usize {
                let p = match cells[idx] {
                    CELL_AIR => 0u32,
                    CELL_SOLID_STD => 1u32,
                    _ => 2u32,
                };
                words[idx / 4] |= p << ((idx % 4) * 8);
            }
            assert_eq!(
                nukkit_sim_world_sync_packed(w, 0, 0, 4, 2, words.as_ptr(), 1024, 8, 1, pal.as_ptr(), 3),
                0
            );
            nukkit_sim_world_finalize_chunk(w, 0, 0);
        }

        // 1. Test pickups:
        // [0] Resting EntityItem at (6.5, 64.0, 6.5) with mot=0 -> should settle on ground and clear OUT_PICKUP_KEEP_SCHEDULED!
        // [1] Magnetic EntityXPOrb at (8.5, 64.5, 8.5) attracted toward (10.5, 65.3, 8.5) -> moves +X/+Y and stays scheduled
        // [2] Resting EntityXPOrb at (6.5, 64.0, 8.5) with mot=0 and no attract -> idle ground check, unschedules!
        // [3] EntityItem near CELL_SPECIAL_FALLBACK at (3.2, 64.0, 3.2) -> falls back to Java!
        let mut p_pos = vec![
            6.5, 64.0, 6.5,
            8.5, 64.5, 8.5,
            6.5, 64.0, 8.5,
            3.2, 64.0, 3.2,
        ];
        let mut p_mot = vec![
            0.0, 0.0, 0.0,
            0.0, 0.0, 0.0,
            0.0, 0.0, 0.0,
            0.0, 0.0, 0.0,
        ];
        let mut p_bb = vec![
            6.375, 64.0, 6.375, 6.625, 64.25, 6.625,
            8.375, 64.5, 8.375, 8.625, 64.75, 8.625,
            6.375, 64.0, 8.375, 6.625, 64.25, 8.625,
            3.075, 64.0, 3.075, 3.325, 64.25, 3.325,
        ];
        let mut p_ys = vec![0.0, 0.0, 0.0, 0.0];
        let p_att = vec![
            0.0, 0.0, 0.0,
            10.5, 65.3, 8.5,
            0.0, 0.0, 0.0,
            0.0, 0.0, 0.0,
        ];
        let p_in = vec![
            IN_PICKUP_ON_GROUND,
            IN_PICKUP_IS_XPORB | IN_PICKUP_HAS_ATTRACT,
            IN_PICKUP_IS_XPORB | IN_PICKUP_ON_GROUND,
            IN_PICKUP_ON_GROUND,
        ];
        let mut p_out = vec![0u32; 4];

        let p_committed = unsafe {
            nukkit_sim_step_pickups_batch(
                w, 0, 4,
                p_pos.as_mut_ptr(), p_mot.as_mut_ptr(), p_bb.as_mut_ptr(),
                p_ys.as_mut_ptr(), p_att.as_ptr(), p_in.as_ptr(), p_out.as_mut_ptr(),
                -64, 319,
            )
        };
        assert_eq!(p_committed, 3);
        assert_ne!(p_out[0] & (OUT_FAST_COMMIT | OUT_ON_GROUND), 0);
        assert_eq!(p_out[0] & OUT_PICKUP_KEEP_SCHEDULED, 0, "resting item must unschedule");
        assert_eq!(p_mot[1], -0.0, "resting item bounce zeroes motionY");

        assert_ne!(p_out[1] & (OUT_FAST_COMMIT | OUT_PICKUP_KEEP_SCHEDULED | OUT_POS_CHANGED), 0);
        assert!(p_pos[3] > 8.5, "magnetic XP orb must accelerate toward player +X");

        assert_ne!(p_out[2] & (OUT_FAST_COMMIT | OUT_ON_GROUND), 0);
        assert_eq!(p_out[2] & OUT_PICKUP_KEEP_SCHEDULED, 0, "resting XP orb must unschedule");

        assert_eq!(p_out[3], OUT_FALLBACK_JAVA, "hazard neighbor must fall back to Java");

        // 2. Test ARCH_SPIDER wall climb toward EAST (+X, yaw=270.0) into wall at (12, 64, 10)
        let mut s_pos = vec![11.2, 64.0, 10.5];
        let mut s_mot = vec![0.0, 0.0, 0.0];
        let mut s_bb = vec![10.5, 64.0, 9.8, 11.9, 64.9, 11.2];
        let mut s_tgt = vec![15.5, 64.0, 10.5];
        let s_fpos = vec![15.5, 64.0, 10.5];
        let mut s_yaw = vec![270.0, 270.0, 0.0];
        let mut s_sm = vec![0, 50];
        let s_in = vec![
            IN_ON_GROUND | IN_HAS_TARGET | IN_HAS_FOLLOW_TARGET | IN_CAN_ROTATE | IN_MOB_AI_ENABLED
                | ((ARCH_SPIDER as u32) << ARCH_SHIFT),
        ];
        let mut s_out = vec![0u32; 1];
        let players = [15.5, 64.0, 10.5];
        let pflags = [PF_TARGETABLE_HOSTILE];

        let s_committed = unsafe {
            nukkit_sim_step_walkers_batch_v3(
                w, 0, 1,
                s_pos.as_mut_ptr(), s_mot.as_mut_ptr(), s_bb.as_mut_ptr(),
                s_tgt.as_mut_ptr(), s_fpos.as_ptr(), s_yaw.as_mut_ptr(),
                s_sm.as_mut_ptr(), s_in.as_ptr(), s_out.as_mut_ptr(),
                players.as_ptr(), pflags.as_ptr(), 1, 101,
                6400.0, -64, 319, 77,
            )
        };
        assert_eq!(s_committed, 1);
        assert_ne!(s_out[0] & OUT_FAST_COMMIT, 0);
        let expected_climb_y = 64.0 + ((0.08f32 * 3.0f32) as f64);
        assert_eq!(s_pos[1].to_bits(), expected_climb_y.to_bits(), "spider must climb vertical wall with exact 0.08f*3f");

        unsafe { nukkit_sim_world_destroy(w) };
    }

    #[test]
    fn step_falling_blocks_sweep_slender_projectiles_and_wave10_archetypes() {
        let w = nukkit_sim_world_create();
        unsafe {
            // Chunk (0,0): floor at y <= 63 (sy=3 SOLID), air at sy=4..6, wall at (12, 66, 8) & special at (4, 65, 4)
            nukkit_sim_world_sync_singleton(w, 0, 0, 3, 1, CELL_SOLID_STD);
            for sy in 4..=6 {
                nukkit_sim_world_sync_singleton(w, 0, 0, sy, 1, CELL_AIR);
            }
            let mut cells = [CELL_AIR; 4096];
            // Solid pillar block at x=12, z=8, y=66 (sy=4, ly=2)
            cells[(12 << 8) | (8 << 4) | 2] = CELL_SOLID_STD;
            // Special block (e.g. lava/fence) at x=4, z=4, y=65 (sy=4, ly=1)
            cells[(4 << 8) | (4 << 4) | 1] = CELL_SPECIAL_FALLBACK;
            let mut words = vec![0u32; 1024];
            let pal = [CELL_AIR, CELL_SOLID_STD, CELL_SPECIAL_FALLBACK];
            for idx in 0..4096usize {
                let p = match cells[idx] {
                    CELL_AIR => 0u32,
                    CELL_SOLID_STD => 1u32,
                    _ => 2u32,
                };
                words[idx / 4] |= p << ((idx % 4) * 8);
            }
            assert_eq!(
                nukkit_sim_world_sync_packed(w, 0, 0, 4, 2, words.as_ptr(), 1024, 8, 1, pal.as_ptr(), 3),
                0
            );
            nukkit_sim_world_finalize_chunk(w, 0, 0);
        }

        // 1. Falling blocks:
        // [0] Clean airborne sand at (8.5, 72.0, 8.5), mot=(0.1, -0.2, 0.0) -> fast commits!
        // [1] Landing sand at (8.5, 64.1, 8.5), mot=(0.0, -0.3, 0.0) -> hits y=64.0 floor -> OUT_FALLBACK_JAVA without mutating!
        // [2] Chunk-crossing sand at (15.9, 72.0, 8.5), mot=(0.3, -0.1, 0.0) -> crosses cx 0->1 -> OUT_FALLBACK_JAVA without mutating!
        // [3] Despawn-due sand (alive_time = 600 -> next = 601) -> OUT_FALLBACK_JAVA!
        let mut fb_pos = vec![
            8.5, 72.0, 8.5,
            8.5, 64.1, 8.5,
            15.9, 72.0, 8.5,
            8.5, 75.0, 8.5,
        ];
        let mut fb_mot = vec![
            0.1, -0.2, 0.0,
            0.0, -0.3, 0.0,
            0.3, -0.1, 0.0,
            0.0, -0.1, 0.0,
        ];
        let mut fb_bb = vec![
            8.01, 72.0, 8.01, 8.99, 72.98, 8.99,
            8.01, 64.1, 8.01, 8.99, 65.08, 8.99,
            15.41, 72.0, 8.01, 16.39, 72.98, 8.99,
            8.01, 75.0, 8.01, 8.99, 75.98, 8.99,
        ];
        let mut fb_ys = vec![0.0, 0.0, 0.0, 0.0];
        let mut fb_clip = vec![0.0; 12];
        let fb_alive = vec![10i32, 15, 20, 600];
        let fb_in = vec![IN_FB_BREAK_ON_LAVA, 0, 0, 0];
        let mut fb_out = vec![0u32; 4];

        let fb_committed = unsafe {
            nukkit_sim_step_falling_blocks_batch(
                w, 0, 4,
                fb_pos.as_mut_ptr(), fb_mot.as_mut_ptr(), fb_bb.as_mut_ptr(),
                fb_ys.as_mut_ptr(), fb_clip.as_mut_ptr(),
                fb_alive.as_ptr(), fb_in.as_ptr(), fb_out.as_mut_ptr(),
                -64, 319, -64, 319,
            )
        };
        assert_eq!(fb_committed, 1);
        assert_ne!(fb_out[0] & OUT_FAST_COMMIT, 0);
        let exp_vy_pre = -0.2f64 - (0.04f32 as f64);
        let exp_y1 = 72.0 + exp_vy_pre;
        let exp_vy_post = exp_vy_pre * ((1.0f32 - 0.02f32) as f64);
        assert_eq!(fb_pos[1].to_bits(), exp_y1.to_bits());
        assert_eq!(fb_mot[1].to_bits(), exp_vy_post.to_bits());
        assert_eq!(fb_out[1], OUT_FALLBACK_JAVA, "landing falling block must fall back before mutation");
        assert_eq!(fb_pos[4], 64.1, "landing fallback must not mutate y");
        assert_eq!(fb_out[2], OUT_FALLBACK_JAVA, "chunk crossing falling block must fall back before friction");
        assert_eq!(fb_pos[6], 15.9, "chunk crossing fallback must not mutate x");
        assert_eq!(fb_out[3], OUT_FALLBACK_JAVA, "aliveTime 600->601 must fall back for despawn");

        // 2. Slender projectile 10-substep sweep:
        // (a) Diagonal flight skimming above floor y=64.0 and missing pillar (12, 66, 8) even though fullSwept overlaps (12, 66, 8)!
        // Start at x=10.5..10.6, y=67.2..67.3 (above y=66..67 at x=12, drops to y=65.2 at x=13.5!)
        // Wait: at substep 5 (x=12.0..12.1), y = 67.2 - 5*0.2 = 66.2 -> overlaps y=66..67! Let's check both hit and miss:
        let hit_substep = unsafe {
            nukkit_sim_sweep_slender_projectile(
                w,
                10.5, 66.45, 8.45, 10.6, 66.55, 8.55,
                0.3, 0.0, 0.0, // reaches x >= 12.0 at substep 4 (next_max_x = 10.6 + 5*0.3 = 12.1 > 12.0 at i=4!)
                -64, 319,
            )
        };
        assert_eq!(hit_substep, 4, "substep 4 (10.6 + 5*0.3 = 12.1) first enters x=[12..13]");

        // Diagonal miss: starts at (10.5, 67.8, 8.45) moving dx=+0.3, dy=-0.25, dz=+0.25 ->
        // broad-phase fullSwept spans x=[10.5..13.6], y=[65.3..67.9], z=[8.45..11.05] (which contains (12,66,8)!),
        // yet at x=[12..13] (substeps 4..8), z is already >= 8.45 + 4*0.25 = 9.45 > 9.0, so EVERY substep misses (12,66,8)!
        let miss_substep = unsafe {
            nukkit_sim_sweep_slender_projectile(
                w,
                10.5, 67.8, 8.45, 10.6, 67.9, 8.55,
                0.3, -0.25, 0.25,
                -64, 319,
            )
        };
        assert_eq!(miss_substep, 10, "diagonal miss must prove all 10 substeps block-free!");

        // Special block at (4, 65, 4) reached on substep 2:
        let special_substep = unsafe {
            nukkit_sim_sweep_slender_projectile(
                w,
                3.35, 65.45, 4.45, 3.45, 65.55, 4.55,
                0.25, 0.0, 0.0, // i=0: max=3.70, i=1: max=3.95, i=2: max=4.20 > 4.0 -> hits (4,65,4)!
                -64, 319,
            )
        };
        assert_eq!(special_substep, 2, "CELL_SPECIAL_FALLBACK must stop sweep at exact substep 2");

        // 3. Polar bear melee guard (`1.05 < d^2 < 1.44` MUST fall back to Java melee!)
        let mut pb_pos = vec![8.0, 64.0, 10.5, 12.88, 64.0, 10.5];
        let mut pb_mot = vec![0.0; 6];
        let mut pb_bb = vec![
            7.35, 64.0, 9.85, 8.65, 65.4, 11.15,
            12.23, 64.0, 9.85, 13.53, 65.4, 11.15,
        ];
        let mut pb_tgt = vec![14.0, 64.0, 10.5, 14.0, 64.0, 10.5];
        let pb_fpos = vec![14.0, 64.0, 10.5, 14.0, 64.0, 10.5];
        let mut pb_yaw = vec![270.0, 270.0, 0.0, 270.0, 270.0, 0.0];
        let mut pb_sm = vec![0, 50, 0, 50];
        let pb_in = vec![
            IN_ON_GROUND | IN_HAS_TARGET | IN_HAS_FOLLOW_TARGET | IN_CAN_ROTATE | IN_MOB_AI_ENABLED
                | ((ARCH_POLAR_BEAR_ADULT as u32) << ARCH_SHIFT),
            IN_ON_GROUND | IN_HAS_TARGET | IN_HAS_FOLLOW_TARGET | IN_CAN_ROTATE | IN_MOB_AI_ENABLED
                | ((ARCH_POLAR_BEAR_ADULT as u32) << ARCH_SHIFT),
        ];
        let mut pb_out = vec![0u32; 2];
        let players = [14.0, 64.0, 10.5];
        let pflags = [PF_TARGETABLE_HOSTILE];
        let pb_committed = unsafe {
            nukkit_sim_step_walkers_batch_v3(
                w, 0, 2,
                pb_pos.as_mut_ptr(), pb_mot.as_mut_ptr(), pb_bb.as_mut_ptr(),
                pb_tgt.as_mut_ptr(), pb_fpos.as_ptr(), pb_yaw.as_mut_ptr(),
                pb_sm.as_mut_ptr(), pb_in.as_ptr(), pb_out.as_mut_ptr(),
                players.as_ptr(), pflags.as_ptr(), 1, 202,
                6400.0, -64, 319, 88,
            )
        };
        assert_eq!(pb_committed, 1);
        assert_ne!(pb_out[0] & OUT_FAST_COMMIT, 0);
        assert_eq!(pb_out[1], OUT_FALLBACK_JAVA, "close polar bear must fall back for <1.44 melee attack");

        // 4. Wave 11: Projectiles batch (airborne arrow, impacting arrow, stuck arrow on solid vs broken block, thrown snowball)
        let mut pr_pos = vec![
            5.5, 68.0, 5.5,   // 0: airborne arrow (open air -> fast commit)
            11.8, 66.5, 8.5,  // 1: arrow hitting pillar (12, 66, 8) -> pre-mutation fallback
            8.5, 64.05, 8.5,  // 2: stuck arrow embedded in solid floor (8, 63, 8) -> fast commit unscheduled
            8.5, 64.05, 8.5,  // 3: stuck arrow whose hit block (8, 70, 8) is AIR -> pre-mutation fallback
            6.5, 69.0, 6.5,   // 4: airborne snowball -> fast commit
        ];
        let mut pr_mot = vec![
            0.6, 0.2, 0.3,
            0.5, 0.0, 0.0,
            0.0, 0.0, 0.0,
            0.0, 0.0, 0.0,
            0.4, 0.1, -0.2,
        ];
        let mut pr_bb = vec![
            5.475, 68.0, 5.475, 5.525, 68.05, 5.525,
            11.775, 66.5, 8.475, 11.825, 66.55, 8.525,
            8.475, 64.05, 8.475, 8.525, 64.10, 8.525,
            8.475, 64.05, 8.475, 8.525, 64.10, 8.525,
            6.375, 69.0, 6.375, 6.625, 69.25, 6.625,
        ];
        let mut pr_ys = vec![0.0f64; 5];
        let mut pr_rot = vec![0.0f64; 10];
        let pr_hit = vec![
            0, 0, 0,
            0, 0, 0,
            8, 63, 8,
            8, 70, 8,
            0, 0, 0,
        ];
        let pr_in = vec![
            PROJ_KIND_ARROW_AIR,
            PROJ_KIND_ARROW_AIR,
            PROJ_KIND_ARROW_STUCK | IN_PROJ_HAS_HIT_BLOCK,
            PROJ_KIND_ARROW_STUCK | IN_PROJ_HAS_HIT_BLOCK,
            PROJ_KIND_SNOWBALL,
        ];
        let mut pr_out = vec![0u32; 5];
        let pr_committed = unsafe {
            nukkit_sim_step_projectiles_batch(
                w, 0, 5,
                pr_pos.as_mut_ptr(), pr_mot.as_mut_ptr(), pr_bb.as_mut_ptr(),
                pr_ys.as_mut_ptr(), pr_rot.as_mut_ptr(), pr_hit.as_ptr(),
                pr_in.as_ptr(), pr_out.as_mut_ptr(),
                -64, 319,
            )
        };
        assert_eq!(pr_committed, 3);
        assert_ne!(pr_out[0] & (OUT_FAST_COMMIT | OUT_PROJ_KEEP_SCHEDULED), 0);
        assert_eq!(pr_mot[1].to_bits(), (0.2f64 - (0.05f32 as f64)).to_bits());
        assert_eq!(pr_out[1], OUT_FALLBACK_JAVA, "arrow hitting pillar must fall back pre-mutation");
        assert_eq!(pr_pos[3], 11.8, "arrow impact fallback must not mutate x");
        assert_eq!(pr_out[2], OUT_FAST_COMMIT, "stuck arrow on solid block commits without keep_scheduled");
        assert_eq!(pr_out[3], OUT_FALLBACK_JAVA, "stuck arrow on broken air block must fall back");
        assert_ne!(pr_out[4] & (OUT_FAST_COMMIT | OUT_PROJ_KEEP_SCHEDULED), 0);
        assert_eq!(pr_mot[13].to_bits(), (0.1f64 - (0.03f32 as f64)).to_bits());

        // 5. Wave 12: Potion/Trident/LlamaSpit projectiles + PrimedTNT batch (airborne, landing, resting, broken support, chunk cross)
        let mut pr12_pos = vec![
            5.5, 69.0, 5.5,   // 0: splash potion (g=0.05f)
            6.5, 69.0, 6.5,   // 1: airborne trident (g=0.05f, 10-substep slender sweep)
            8.5, 64.05, 8.5,  // 2: stuck trident embedded in solid floor (8, 63, 8)
            7.5, 69.0, 7.5,   // 3: llama spit (g=0.001f)
        ];
        let mut pr12_mot = vec![
            0.3, 0.1, 0.2,
            0.5, 0.15, 0.25,
            0.0, 0.0, 0.0,
            0.4, 0.05, -0.1,
        ];
        let mut pr12_bb = vec![
            5.375, 69.0, 5.375, 5.625, 69.25, 5.625,
            6.475, 69.0, 6.475, 6.525, 69.05, 6.525,
            8.475, 64.05, 8.475, 8.525, 64.10, 8.525,
            7.35, 69.0, 7.35, 7.65, 69.3, 7.65,
        ];
        let mut pr12_ys = vec![0.0f64; 4];
        let mut pr12_rot = vec![0.0f64; 8];
        let pr12_hit = vec![0, 0, 0, 0, 0, 0, 8, 63, 8, 0, 0, 0];
        let pr12_in = vec![
            PROJ_KIND_POTION,
            PROJ_KIND_TRIDENT_AIR,
            PROJ_KIND_TRIDENT_STUCK | IN_PROJ_HAS_HIT_BLOCK,
            PROJ_KIND_LLAMA_SPIT,
        ];
        let mut pr12_out = vec![0u32; 4];
        let pr12_committed = unsafe {
            nukkit_sim_step_projectiles_batch(
                w, 0, 4,
                pr12_pos.as_mut_ptr(), pr12_mot.as_mut_ptr(), pr12_bb.as_mut_ptr(),
                pr12_ys.as_mut_ptr(), pr12_rot.as_mut_ptr(), pr12_hit.as_ptr(),
                pr12_in.as_ptr(), pr12_out.as_mut_ptr(),
                -64, 319,
            )
        };
        assert_eq!(pr12_committed, 4);
        assert_eq!(pr12_mot[1].to_bits(), (0.1f64 - (0.05f32 as f64)).to_bits());
        assert_eq!(pr12_mot[4].to_bits(), (0.15f64 - (0.05f32 as f64)).to_bits());
        assert_eq!(pr12_out[2], OUT_FAST_COMMIT, "stuck trident on solid block commits without keep_scheduled");
        assert_eq!(pr12_mot[10].to_bits(), (0.05f64 - (0.001f32 as f64)).to_bits());

        let mut tnt_pos = vec![
            5.5, 70.0, 5.5,   // 0: airborne TNT
            6.5, 64.10, 6.5,  // 1: TNT landing onto floor y=64.0
            7.5, 64.0, 7.5,   // 2: resting TNT on solid stone floor (7, 63, 7) with -0.0 motionY
            15.9, 68.0, 8.5,  // 3: chunk-crossing TNT -> pre-mutation fallback
        ];
        let mut tnt_mot = vec![
            0.2, -0.1, 0.1,
            0.2, -0.25, 0.0,
            0.0, -0.0, 0.0,
            0.3, -0.05, 0.0,
        ];
        let mut tnt_bb = vec![
            5.01, 70.0, 5.01, 5.99, 70.98, 5.99,
            6.01, 64.10, 6.01, 6.99, 65.08, 6.99,
            7.01, 64.0, 7.01, 7.99, 64.98, 7.99,
            15.41, 68.0, 8.01, 16.39, 68.98, 8.99,
        ];
        let mut tnt_ys = vec![0.0f64; 4];
        let mut tnt_clip = vec![0.0f64; 12];
        let tnt_in = vec![0, 0, IN_TNT_ON_GROUND, 0];
        let mut tnt_out = vec![0u32; 4];
        let tnt_committed = unsafe {
            nukkit_sim_step_tnt_batch(
                w, 0, 4,
                tnt_pos.as_mut_ptr(), tnt_mot.as_mut_ptr(), tnt_bb.as_mut_ptr(),
                tnt_ys.as_mut_ptr(), tnt_clip.as_mut_ptr(),
                tnt_in.as_ptr(), tnt_out.as_mut_ptr(),
                -64, 319,
            )
        };
        assert_eq!(tnt_committed, 3);
        assert_ne!(tnt_out[0] & (OUT_FAST_COMMIT | OUT_MOVED), 0);
        assert_ne!(tnt_out[1] & (OUT_FAST_COMMIT | OUT_ON_GROUND | OUT_COLLIDED_V | OUT_MOVED), 0);
        assert_eq!(tnt_pos[4], 64.0, "landing TNT must clamp cleanly onto floor y=64.0");
        assert_eq!(tnt_mot[4], 0.0, "pre-bounce vertical motion after floor clip is +0.0");
        assert_eq!(tnt_out[2] & (OUT_FAST_COMMIT | OUT_ON_GROUND), OUT_FAST_COMMIT | OUT_ON_GROUND);
        assert_eq!(tnt_out[2] & OUT_MOVED, 0, "resting 0-motion TNT must not set OUT_MOVED");
        assert_eq!(tnt_mot[7].to_bits(), (-0.0f64).to_bits(), "-0.0 * 0.98f preserves -0.0 sign bit before Java * -0.5");
        assert_eq!(tnt_out[3], OUT_FALLBACK_JAVA, "chunk crossing TNT must fall back pre-mutation");
        assert_eq!(tnt_pos[9], 15.9, "chunk crossing fallback must not mutate x");

        // Wave 13: Test 6th lane `nukkit_sim_step_jumpers_batch` (chasing Slime hops + resting Rabbit + WindCharge/SmallFireBall)
        let mut j_pos = vec![
            6.5, 64.0, 6.5,
            8.5, 64.0, 8.5,
        ];
        let mut j_mot = vec![
            0.0, 0.0, 0.0,
            0.0, 0.0, 0.0,
        ];
        let mut j_bb = vec![
            5.99, 64.0, 5.99, 7.01, 65.02, 7.01,
            8.36935, 64.0, 8.36935, 8.63065, 64.2613, 8.63065,
        ];
        let mut j_tgt = vec![0.0f64; 6];
        let j_follow = vec![
            10.5, 64.0, 10.5,
            0.0, 0.0, 0.0,
        ];
        let mut j_yaw = vec![0.0f64, 45.0f64];
        let mut j_sm = vec![0, 40, 20, 40];
        let j_players = vec![10.5f64, 64.0, 10.5];
        let j_pflags = vec![PF_TARGETABLE_HOSTILE];
        let j_in = vec![
            IN_ON_GROUND | IN_HAS_FOLLOW_TARGET | IN_CAN_ROTATE | IN_MOB_AI_ENABLED | ((JUMP_ARCH_SLIME_S1 as u32) << ARCH_SHIFT),
            IN_ON_GROUND | IN_CAN_ROTATE | IN_MOB_AI_ENABLED | ((JUMP_ARCH_RABBIT_ADULT as u32) << ARCH_SHIFT),
        ];
        let mut j_out = vec![0u32; 2];
        let j_committed = unsafe {
            nukkit_sim_step_jumpers_batch(
                w, 0, 2,
                j_pos.as_mut_ptr(), j_mot.as_mut_ptr(), j_bb.as_mut_ptr(),
                j_tgt.as_mut_ptr(), j_follow.as_ptr(), j_yaw.as_mut_ptr(),
                j_sm.as_mut_ptr(), j_in.as_ptr(), j_out.as_mut_ptr(),
                j_players.as_ptr(), j_pflags.as_ptr(), 1, 77,
                6400.0, -64, 319, 12345,
            )
        };
        assert_eq!(j_committed, 2);
        assert_ne!(j_out[0] & (OUT_FAST_COMMIT | OUT_MOVED | OUT_POS_CHANGED | OUT_MOT_CHANGED | OUT_YAW_CHANGED), 0);
        assert!(j_pos[1] > 64.39, "chasing Slime with positive motionX/Z must hop with gravity * 5");
        assert_eq!(j_out[1] & (OUT_FAST_COMMIT | OUT_STAY_MOVE_CHANGED | OUT_ON_GROUND), OUT_FAST_COMMIT | OUT_STAY_MOVE_CHANGED | OUT_ON_GROUND);
        assert_eq!(j_sm[2], 19, "resting Rabbit must decrement stayTime without hopping");

        // Wave 13 projectiles: WindCharge (g=0.0, drag=0.01f), GhastFireBall (g=0.001f, drag=0.01f), SmallFireBall (g=0.001f, drag=0.005f), WitherSkull (g=0.001f, drag=0.01f)
        let mut pr13_pos = vec![
            6.5, 69.0, 6.5,
            7.5, 69.0, 7.5,
            8.5, 69.0, 8.5,
            9.5, 69.0, 9.5,
        ];
        let mut pr13_mot = vec![
            0.5, 0.2, -0.3,
            0.4, 0.1, 0.2,
            0.6, 0.05, -0.1,
            0.3, -0.05, 0.4,
        ];
        let mut pr13_bb = vec![
            6.34375, 69.0, 6.34375, 6.65625, 69.3125, 6.65625,
            7.0, 69.0, 7.0, 8.0, 70.0, 8.0,
            8.345, 69.0, 8.345, 8.655, 69.31, 8.655,
            9.345, 69.0, 9.345, 9.655, 69.31, 9.655,
        ];
        let mut pr13_ys = vec![0.0f64; 4];
        let mut pr13_rot = vec![0.0f64; 8];
        let pr13_hit = vec![0i32; 12];
        let pr13_in = vec![
            PROJ_KIND_WIND_CHARGE,
            PROJ_KIND_GHAST_FIREBALL,
            PROJ_KIND_SMALL_FIREBALL,
            PROJ_KIND_WITHER_SKULL,
        ];
        let mut pr13_out = vec![0u32; 4];
        let pr13_committed = unsafe {
            nukkit_sim_step_projectiles_batch(
                w, 0, 4,
                pr13_pos.as_mut_ptr(), pr13_mot.as_mut_ptr(), pr13_bb.as_mut_ptr(),
                pr13_ys.as_mut_ptr(), pr13_rot.as_mut_ptr(), pr13_hit.as_ptr(),
                pr13_in.as_ptr(), pr13_out.as_mut_ptr(),
                -64, 319,
            )
        };
        assert_eq!(pr13_committed, 4);
        let drag_01 = (1.0f32 - 0.01f32) as f64;
        let drag_005 = (1.0f32 - 0.005f32) as f64;
        assert_eq!(pr13_mot[0].to_bits(), (0.5f64 * drag_01).to_bits(), "WindCharge horizontal drag 0.01f");
        assert_eq!(pr13_mot[1].to_bits(), 0.2f64.to_bits(), "WindCharge has zero gravity and no vertical drag");
        assert_eq!(pr13_mot[3].to_bits(), (0.4f64 * drag_01).to_bits());
        assert_eq!(pr13_mot[4].to_bits(), (0.1f64 - (0.001f32 as f64)).to_bits());
        assert_eq!(pr13_mot[6].to_bits(), (0.6f64 * drag_005).to_bits(), "SmallFireBall uses 0.005f horizontal drag");
        assert_eq!(pr13_mot[7].to_bits(), (0.05f64 - (0.001f32 as f64)).to_bits());
        assert_eq!(pr13_mot[9].to_bits(), (0.3f64 * drag_01).to_bits());
        assert_eq!(pr13_mot[10].to_bits(), (-0.05f64 - (0.001f32 as f64)).to_bits());

        // Wave 13: Test `nukkit_sim_astar_safe_walker` on clean mirrored chunk (2, 2) (x=32..47, z=32..47)
        unsafe {
            nukkit_sim_world_sync_singleton(w, 2, 2, 3, 1, CELL_SOLID_STD);
            for sy in 4..=6 {
                nukkit_sim_world_sync_singleton(w, 2, 2, sy, 1, CELL_AIR);
            }
            nukkit_sim_world_finalize_chunk(w, 2, 2);
        }
        let mut safe_path = vec![0i32; 128 * 3];
        let safe_len = unsafe {
            nukkit_sim_astar_safe_walker(w, 34, 64, 34, 44, 64, 42, 1, 100, safe_path.as_mut_ptr(), 128)
        };
        assert!(safe_len > 0, "safe A* must reach exact goal cell on clean mirrored floor");
        let last_base = ((safe_len as usize) - 1) * 3;
        assert_eq!((safe_path[last_base], safe_path[last_base + 1], safe_path[last_base + 2]), (44, 64, 42));

        // Build a sealed 1-chunk stone box around (35, 64, 35) in chunk (2, 2) and verify certified single-chunk unreachable (-3)
        let mut dense_words = vec![0u32; 4096 / 8];
        let pal_classes = [CELL_AIR, CELL_SOLID_STD, CELL_SPECIAL_FALLBACK];
        fn set_cell_4bit(words: &mut [u32], lx: usize, ly: usize, lz: usize, cls_idx: u32) {
            let idx = (lx << 8) | (lz << 4) | ly;
            let w_idx = idx >> 3;
            let shift = (idx & 7) * 4;
            words[w_idx] = (words[w_idx] & !(0xF << shift)) | ((cls_idx & 0xF) << shift);
        }
        for dx in -1i32..=1 {
            for dz in -1i32..=1 {
                if dx == 0 && dz == 0 {
                    continue;
                }
                for ly in 0..=2usize {
                    set_cell_4bit(&mut dense_words, (3 + dx) as usize, ly, (3 + dz) as usize, 1);
                }
            }
        }
        unsafe {
            nukkit_sim_world_sync_packed(
                w, 2, 2, 4, 2,
                dense_words.as_ptr(), dense_words.len() as i32, 4, 1,
                pal_classes.as_ptr(), pal_classes.len() as i32,
            );
            nukkit_sim_world_finalize_chunk(w, 2, 2);
        }
        let sealed_rc = unsafe {
            nukkit_sim_astar_safe_walker(w, 35, 64, 35, 44, 64, 42, 1, 100, safe_path.as_mut_ptr(), 128)
        };
        assert_eq!(sealed_rc, ASTAR_CERTIFIED_UNREACHABLE_SINGLE_CHUNK);

        // Place CELL_SPECIAL_FALLBACK at (41, 64, 41) (local 9, 0, 9 in chunk 2, 2) and verify -1 Java fallback
        set_cell_4bit(&mut dense_words, 9, 0, 9, 2);
        unsafe {
            nukkit_sim_world_sync_packed(
                w, 2, 2, 4, 3,
                dense_words.as_ptr(), dense_words.len() as i32, 4, 1,
                pal_classes.as_ptr(), pal_classes.len() as i32,
            );
            nukkit_sim_world_finalize_chunk(w, 2, 2);
        }
        let special_rc = unsafe {
            nukkit_sim_astar_safe_walker(w, 40, 64, 41, 43, 64, 41, 1, 100, safe_path.as_mut_ptr(), 128)
        };
        assert_eq!(special_rc, -1, "touching CELL_SPECIAL_FALLBACK must return -1 for exact Java fallback");

        unsafe { nukkit_sim_world_destroy(w) };
    }

    #[test]
    fn spatial_sap_and_raycast_batch_and_amanatides_woo_exact_parity() {
        // 1. Test SAP against O(N^2) reference on 80 overlapping and scattered entity AABBs
        let n = 80usize;
        let mut bbs = Vec::with_capacity(n * 6);
        for i in 0..n {
            let cx = ((i * 7) % 13) as f64 * 0.45;
            let cy = 64.0 + ((i % 3) as f64) * 0.5;
            let cz = ((i * 11) % 13) as f64 * 0.45;
            bbs.extend_from_slice(&[cx - 0.3, cy, cz - 0.3, cx + 0.3, cy + 1.8, cz + 0.3]);
        }

        let mut expected_pairs = Vec::new();
        for i in 0..n {
            let a = [bbs[i * 6], bbs[i * 6 + 1], bbs[i * 6 + 2], bbs[i * 6 + 3], bbs[i * 6 + 4], bbs[i * 6 + 5]];
            for j in (i + 1)..n {
                let b = [bbs[j * 6], bbs[j * 6 + 1], bbs[j * 6 + 2], bbs[j * 6 + 3], bbs[j * 6 + 4], bbs[j * 6 + 5]];
                if boxes_intersect_eps(&a, &b, 0.0) {
                    expected_pairs.push(i as i32);
                    expected_pairs.push(j as i32);
                }
            }
        }

        let mut actual_pairs = vec![0i32; 4096 * 2];
        let pair_cnt = unsafe {
            nukkit_sim_spatial_collide_pairs(
                bbs.as_ptr(),
                n as i32,
                0.0,
                actual_pairs.as_mut_ptr(),
                4096,
            )
        };
        assert!(pair_cnt > 0);
        assert_eq!(pair_cnt as usize * 2, expected_pairs.len());
        assert_eq!(&actual_pairs[..pair_cnt as usize * 2], expected_pairs.as_slice());

        // 2. Test batch raycast (stop_on_first and collect-all)
        let boxes = [
            10.0, 64.0, 10.0, 11.2, 66.4, 11.2, // miss
            2.4, 63.9, -0.6, 3.6, 66.3, 0.6,    // hit #1 (index 1)
            4.0, 63.9, -0.6, 5.2, 66.3, 0.6,    // hit #2 (index 2)
        ];
        let first_hit = unsafe {
            nukkit_sim_raycast_aabb_batch(
                0.0, 65.62, 0.0,
                1.0, 0.0, 0.0,
                6.0, 1.0e-9,
                boxes.as_ptr(), 3, 1, std::ptr::null_mut(), 0,
            )
        };
        assert_eq!(first_hit, 1);

        let mut all_hits = [0i32; 3];
        let total_hits = unsafe {
            nukkit_sim_raycast_aabb_batch(
                0.0, 65.62, 0.0,
                1.0, 0.0, 0.0,
                6.0, 1.0e-9,
                boxes.as_ptr(), 3, 0, all_hits.as_mut_ptr(), 3,
            )
        };
        assert_eq!(total_hits, 2);
        assert_eq!(&all_hits[..2], &[1, 2]);

        // 3. Test Amanatides-Woo wall LOS on `build_flat_arena_world()` (wall at x == 0, y = 64..67)
        let w = build_flat_arena_world();
        let mut wall_xyz = [0i32; 3];
        let clear_rc = unsafe {
            nukkit_sim_amanatides_woo_wall(w, 5.5, 65.62, 5.5, 9.5, 65.0, 5.5, -64, 319, wall_xyz.as_mut_ptr())
        };
        assert_eq!(clear_rc, 0);
        let blocked_rc = unsafe {
            nukkit_sim_amanatides_woo_wall(w, -1.5, 65.62, 5.5, 2.5, 65.0, 5.5, -64, 319, wall_xyz.as_mut_ptr())
        };
        assert_eq!(blocked_rc, 1);
        assert_eq!(wall_xyz, [0, 65, 5]);
        unsafe { nukkit_sim_world_destroy(w) };
    }

    #[test]
    fn liquid_flow_directions_and_inventory_slot_matcher_work() {
        // 1. Liquid flow: drop-off at (+2, 0) (`dx = +2, dz = 0`) should pick `+X` (direction bit 1 -> mask 2)
        let mut grid = [0i8; 121]; // all CAN_FLOW (0)
        grid[(2 + 5) * 11 + 5] = 1; // CAN_FLOW_DOWN at (+2, 0)
        let dirs = unsafe { nukkit_sim_liquid_flow_directions(grid.as_ptr(), 4, 1) };
        assert_eq!(dirs, 2);

        // All 4 sides blocked: skip_all_blocked=1 -> 0, skip_all_blocked=0 -> 15
        let mut blocked = [0i8; 121];
        blocked[4 * 11 + 5] = -1;
        blocked[6 * 11 + 5] = -1;
        blocked[5 * 11 + 4] = -1;
        blocked[5 * 11 + 6] = -1;
        assert_eq!(unsafe { nukkit_sim_liquid_flow_directions(blocked.as_ptr(), 4, 1) }, 0);
        assert_eq!(unsafe { nukkit_sim_liquid_flow_directions(blocked.as_ptr(), 4, 0) }, 15);

        // 2. Inventory slot matcher (54-slot double chest -> full 5-slot hopper with 1 partial slot)
        let pack = |key: u64, count: u64, max_s: u64| -> u64 { key | (count << 48) | (max_s << 56) };
        let mut src = [0u64; 54];
        src[3] = pack(0x0001_0000, 64, 64); // stone (no match)
        src[41] = pack(0x0108_0000, 12, 64); // diamond (matches dst[2] partial)
        src[53] = pack(0x0108_0000, 1, 64); // diamond (matches dst[2] partial)
        let dst = [
            pack(0x0003_0000, 64, 64),
            pack(0x0004_0000, 64, 64),
            pack(0x0108_0000, 63, 64), // partial diamond stack!
            pack(0x0005_0000, 64, 64),
            pack(0x0006_0000, 64, 64),
        ];
        let mask = unsafe { nukkit_sim_match_inventory_slots(src.as_ptr(), 54, dst.as_ptr(), 5) };
        assert_eq!(mask, (1u64 << 41) | (1u64 << 53));
    }

    #[test]
    fn sync_chunk_batch_matches_per_section_sync_across_1_2_3_4_8_bit_and_singletons() {
        let w_ref = nukkit_sim_world_create();
        let w_bat = nukkit_sim_world_create();

        // Build 4 sections: sy=-4 singleton bedrock (SOLID), sy=0 1-bit [AIR, SOLID],
        // sy=1 4-bit [AIR, SOLID, SPECIAL], sy=2 3-bit padded [AIR, SOLID, SOLID, AIR, SPECIAL]
        let mut words_1b = vec![0xAAAA_5555u32; 128];
        words_1b[7] = 0xFFFF_0000;
        let pal_1b = [CELL_AIR, CELL_SOLID_STD];

        let mut words_4b = vec![0x0102_0100u32; 512];
        words_4b[19] = 0x2211_0012;
        let pal_4b = [CELL_AIR, CELL_SOLID_STD, CELL_SPECIAL_FALLBACK];

        let mut words_3b = vec![0x1249_2492u32; 410];
        words_3b[409] = 0x0000_0024;
        let pal_3b = [CELL_AIR, CELL_SOLID_STD, CELL_SOLID_STD, CELL_AIR, CELL_SPECIAL_FALLBACK];

        unsafe {
            assert_eq!(nukkit_sim_world_sync_singleton(w_ref, 3, -5, -4, 1, CELL_SOLID_STD), 0);
            assert_eq!(
                nukkit_sim_world_sync_packed(
                    w_ref, 3, -5, 0, 1, words_1b.as_ptr(), 128, 1, 1, pal_1b.as_ptr(), 2
                ),
                0
            );
            assert_eq!(
                nukkit_sim_world_sync_packed(
                    w_ref, 3, -5, 1, 1, words_4b.as_ptr(), 512, 4, 1, pal_4b.as_ptr(), 3
                ),
                0
            );
            assert_eq!(
                nukkit_sim_world_sync_packed(
                    w_ref, 3, -5, 2, 1, words_3b.as_ptr(), 410, 3, 0, pal_3b.as_ptr(), 5
                ),
                0
            );
            nukkit_sim_world_finalize_chunk(w_ref, 3, -5);
        }

        let mut all_words = Vec::new();
        let w1_off = all_words.len() as i32;
        all_words.extend_from_slice(&words_1b);
        let w4_off = all_words.len() as i32;
        all_words.extend_from_slice(&words_4b);
        let w3_off = all_words.len() as i32;
        all_words.extend_from_slice(&words_3b);

        let mut all_pal = Vec::new();
        let p1_off = all_pal.len() as i32;
        all_pal.extend_from_slice(&pal_1b);
        let p4_off = all_pal.len() as i32;
        all_pal.extend_from_slice(&pal_4b);
        let p3_off = all_pal.len() as i32;
        all_pal.extend_from_slice(&pal_3b);

        let desc = [
            -4, 0, 0,      0,   CELL_SOLID_STD as i32, 0,      0,
             0, 1, w1_off, 128, 1,                     p1_off, 2,
             1, 1, w4_off, 512, 4,                     p4_off, 3,
             2, 2, w3_off, 410, 3,                     p3_off, 5,
        ];
        let rc = unsafe {
            nukkit_sim_world_sync_chunk_batch(
                w_bat,
                3,
                -5,
                4,
                desc.as_ptr(),
                all_words.as_ptr(),
                all_words.len() as i32,
                all_pal.as_ptr(),
                all_pal.len() as i32,
                1,
            )
        };
        assert_eq!(rc, 0);

        let col_ref = unsafe { (&*w_ref).get_column(3, -5).unwrap() };
        let col_bat = unsafe { (&*w_bat).get_column(3, -5).unwrap() };
        assert_eq!(col_ref.caches_ready, col_bat.caches_ready);
        assert_eq!(col_ref.top_solid_y, col_bat.top_solid_y);
        assert_eq!(col_ref.surface_state, col_bat.surface_state);
        for sy in [-4, 0, 1, 2] {
            for lx in 0..16 {
                for lz in 0..16 {
                    let cidx = (lx << 4) | lz;
                    assert_eq!(
                        col_ref.section_col_masks(sy, cidx, 0xFFFF),
                        col_bat.section_col_masks(sy, cidx, 0xFFFF),
                        "mask mismatch sy={sy} lx={lx} lz={lz}"
                    );
                    for ly in 0..16 {
                        let y = (sy << 4) + ly;
                        assert_eq!(
                            col_ref.cell(lx, y, lz),
                            col_bat.cell(lx, y, lz),
                            "cell mismatch sy={sy} lx={lx} ly={ly} lz={lz}"
                        );
                    }
                }
            }
        }

        unsafe {
            nukkit_sim_world_destroy(w_ref);
            nukkit_sim_world_destroy(w_bat);
        }
    }
}
