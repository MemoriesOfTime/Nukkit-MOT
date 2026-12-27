//! Zero-allocation binary Minecraft NBT transcoder & structural validator (`nbt.rs`).
//!
//! Directly converts single or concatenated binary NBT root tags across all three formats used by
//! Bedrock & Java worlds without constructing intermediate `CompoundTag` / `HashMap` / `String`
//! objects on the JVM heap:
//! - `FMT_LE = 0`: Bedrock LevelDB disk format (fixed-width Little-Endian integers, `u16 LE` UTF-8 lengths)
//! - `FMT_BE = 1`: Java / Anvil / GZip format (fixed-width Big-Endian integers, `u16 BE` UTF-8 lengths)
//! - `FMT_NETWORK = 2`: Bedrock Network wire format (LE `i16`/`f32`/`f64`, ZigZag `VarInt` for `TAG_Int`,
//!   array/list lengths, and `TAG_Int_Array` elements; ZigZag `VarLong` for `TAG_Long` and `TAG_Long_Array`
//!   elements; Unsigned `VarInt` for tag names and `TAG_String` UTF-8 byte lengths).

pub const FMT_LE: i32 = 0;
pub const FMT_BE: i32 = 1;
pub const FMT_NETWORK: i32 = 2;
pub const FMT_NETWORK_BE: i32 = 3;

#[inline(always)]
fn is_be_fmt(fmt: i32) -> bool {
    fmt == FMT_BE || fmt == FMT_NETWORK_BE
}

#[inline(always)]
fn is_net_fmt(fmt: i32) -> bool {
    fmt == FMT_NETWORK || fmt == FMT_NETWORK_BE
}

pub const ERR_INVALID_ARG: i32 = -1;
pub const ERR_INSUFFICIENT_SPACE: i32 = -2;
pub const ERR_CORRUPT_NBT: i32 = -3;
pub const ERR_DEPTH_EXCEEDED: i32 = -4;
pub const ERR_STRING_TOO_LONG: i32 = -5;
pub const ERR_NOT_COMPOUND_ROOT: i32 = -6;

pub const TAPE_FLAG_NAME_ASCII: u64 = 1 << 0;
pub const TAPE_FLAG_STR_ASCII: u64 = 1 << 1;
pub const TAPE_FLAG_COMPOUND_DUP_KEYS: u64 = 1 << 2;

const TAG_END: u8 = 0;
const TAG_BYTE: u8 = 1;
const TAG_SHORT: u8 = 2;
const TAG_INT: u8 = 3;
const TAG_LONG: u8 = 4;
const TAG_FLOAT: u8 = 5;
const TAG_DOUBLE: u8 = 6;
const TAG_BYTE_ARRAY: u8 = 7;
const TAG_STRING: u8 = 8;
const TAG_LIST: u8 = 9;
const TAG_COMPOUND: u8 = 10;
const TAG_INT_ARRAY: u8 = 11;
const TAG_LONG_ARRAY: u8 = 12;

#[inline(always)]
fn encode_zigzag32(v: i32) -> u32 {
    ((v << 1) ^ (v >> 31)) as u32
}

#[inline(always)]
fn decode_zigzag32(v: u32) -> i32 {
    ((v >> 1) as i32) ^ -((v & 1) as i32)
}

#[inline(always)]
fn encode_zigzag64(v: i64) -> u64 {
    ((v << 1) ^ (v >> 63)) as u64
}

#[inline(always)]
fn decode_zigzag64(v: u64) -> i64 {
    ((v >> 1) as i64) ^ -((v & 1) as i64)
}

#[inline(always)]
fn read_u8(src: &[u8], pos: &mut usize) -> Result<u8, i32> {
    if *pos >= src.len() {
        return Err(ERR_CORRUPT_NBT);
    }
    let b = unsafe { *src.get_unchecked(*pos) };
    *pos += 1;
    Ok(b)
}

#[inline(always)]
fn write_u8(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: u8) -> Result<(), i32> {
    if let Some(out) = dst.as_deref_mut() {
        if *pos >= out.len() {
            return Err(ERR_INSUFFICIENT_SPACE);
        }
        unsafe {
            *out.get_unchecked_mut(*pos) = v;
        }
    }
    *pos = pos.checked_add(1).ok_or(ERR_INSUFFICIENT_SPACE)?;
    Ok(())
}

#[inline(always)]
fn write_slice(dst: &mut Option<&mut [u8]>, pos: &mut usize, bytes: &[u8]) -> Result<(), i32> {
    let next = pos.checked_add(bytes.len()).ok_or(ERR_INSUFFICIENT_SPACE)?;
    if let Some(out) = dst.as_deref_mut() {
        if next > out.len() {
            return Err(ERR_INSUFFICIENT_SPACE);
        }
        out[*pos..next].copy_from_slice(bytes);
    }
    *pos = next;
    Ok(())
}

#[inline(always)]
fn read_unsigned_varint(src: &[u8], pos: &mut usize) -> Result<u64, i32> {
    let mut val = 0u64;
    for step in 0..5u32 {
        let b = read_u8(src, pos)?;
        if step == 4 && (b & 0xF0) != 0 {
            return Err(ERR_CORRUPT_NBT);
        }
        val |= ((b & 0x7F) as u64) << (step * 7);
        if (b & 0x80) == 0 {
            return Ok(val);
        }
    }
    Err(ERR_CORRUPT_NBT)
}

#[inline(always)]
fn read_unsigned_varlong(src: &[u8], pos: &mut usize) -> Result<u64, i32> {
    let mut val = 0u64;
    for step in 0..10u32 {
        let b = read_u8(src, pos)?;
        val |= ((b & 0x7F) as u64) << (step * 7);
        if (b & 0x80) == 0 {
            return Ok(val);
        }
    }
    Err(ERR_CORRUPT_NBT)
}

#[inline(always)]
fn write_unsigned_varint(dst: &mut Option<&mut [u8]>, pos: &mut usize, mut v: u32) -> Result<(), i32> {
    while (v & !0x7Fu32) != 0 {
        write_u8(dst, pos, ((v as u8) & 0x7F) | 0x80)?;
        v >>= 7;
    }
    write_u8(dst, pos, v as u8)
}

#[inline(always)]
fn write_unsigned_varlong(dst: &mut Option<&mut [u8]>, pos: &mut usize, mut v: u64) -> Result<(), i32> {
    while (v & !0x7Fu64) != 0 {
        write_u8(dst, pos, ((v as u8) & 0x7F) | 0x80)?;
        v >>= 7;
    }
    write_u8(dst, pos, v as u8)
}

#[inline(always)]
fn read_i16(src: &[u8], pos: &mut usize, fmt: i32) -> Result<i16, i32> {
    if src.len().saturating_sub(*pos) < 2 {
        return Err(ERR_CORRUPT_NBT);
    }
    let b0 = src[*pos];
    let b1 = src[*pos + 1];
    *pos += 2;
    Ok(if is_be_fmt(fmt) {
        i16::from_be_bytes([b0, b1])
    } else {
        i16::from_le_bytes([b0, b1])
    })
}

#[inline(always)]
fn write_i16(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: i16, fmt: i32) -> Result<(), i32> {
    let bytes = if is_be_fmt(fmt) {
        v.to_be_bytes()
    } else {
        v.to_le_bytes()
    };
    write_slice(dst, pos, &bytes)
}

#[inline(always)]
fn read_fixed_u32(src: &[u8], pos: &mut usize, fmt: i32) -> Result<u32, i32> {
    if src.len().saturating_sub(*pos) < 4 {
        return Err(ERR_CORRUPT_NBT);
    }
    let mut b = [0u8; 4];
    b.copy_from_slice(&src[*pos..*pos + 4]);
    *pos += 4;
    Ok(if is_be_fmt(fmt) {
        u32::from_be_bytes(b)
    } else {
        u32::from_le_bytes(b)
    })
}

#[inline(always)]
fn write_fixed_u32(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: u32, fmt: i32) -> Result<(), i32> {
    let bytes = if is_be_fmt(fmt) {
        v.to_be_bytes()
    } else {
        v.to_le_bytes()
    };
    write_slice(dst, pos, &bytes)
}

#[inline(always)]
fn read_fixed_u64(src: &[u8], pos: &mut usize, fmt: i32) -> Result<u64, i32> {
    if src.len().saturating_sub(*pos) < 8 {
        return Err(ERR_CORRUPT_NBT);
    }
    let mut b = [0u8; 8];
    b.copy_from_slice(&src[*pos..*pos + 8]);
    *pos += 8;
    Ok(if is_be_fmt(fmt) {
        u64::from_be_bytes(b)
    } else {
        u64::from_le_bytes(b)
    })
}

#[inline(always)]
fn write_fixed_u64(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: u64, fmt: i32) -> Result<(), i32> {
    let bytes = if is_be_fmt(fmt) {
        v.to_be_bytes()
    } else {
        v.to_le_bytes()
    };
    write_slice(dst, pos, &bytes)
}

#[inline(always)]
fn read_nbt_int(src: &[u8], pos: &mut usize, fmt: i32) -> Result<i32, i32> {
    if is_net_fmt(fmt) {
        let raw = read_unsigned_varint(src, pos)?;
        Ok(decode_zigzag32(raw as u32))
    } else {
        Ok(read_fixed_u32(src, pos, fmt)? as i32)
    }
}

#[inline(always)]
fn write_nbt_int(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: i32, fmt: i32) -> Result<(), i32> {
    if is_net_fmt(fmt) {
        write_unsigned_varint(dst, pos, encode_zigzag32(v))
    } else {
        write_fixed_u32(dst, pos, v as u32, fmt)
    }
}

#[inline(always)]
fn read_nbt_long(src: &[u8], pos: &mut usize, fmt: i32) -> Result<i64, i32> {
    if is_net_fmt(fmt) {
        let raw = read_unsigned_varlong(src, pos)?;
        Ok(decode_zigzag64(raw))
    } else {
        Ok(read_fixed_u64(src, pos, fmt)? as i64)
    }
}

#[inline(always)]
fn write_nbt_long(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: i64, fmt: i32) -> Result<(), i32> {
    if is_net_fmt(fmt) {
        write_unsigned_varlong(dst, pos, encode_zigzag64(v))
    } else {
        write_fixed_u64(dst, pos, v as u64, fmt)
    }
}

#[inline(always)]
fn transcode_utf(
    src: &[u8],
    rpos: &mut usize,
    src_fmt: i32,
    dst: &mut Option<&mut [u8]>,
    wpos: &mut usize,
    dst_fmt: i32,
) -> Result<(), i32> {
    let str_len: usize = if is_net_fmt(src_fmt) {
        let raw = read_unsigned_varint(src, rpos)?;
        if raw > (i32::MAX as u64) {
            return Err(ERR_CORRUPT_NBT);
        }
        raw as usize
    } else {
        (read_i16(src, rpos, src_fmt)? as u16) as usize
    };
    if src.len().saturating_sub(*rpos) < str_len {
        return Err(ERR_CORRUPT_NBT);
    }
    let payload = &src[*rpos..*rpos + str_len];
    *rpos += str_len;

    if is_net_fmt(dst_fmt) {
        write_unsigned_varint(dst, wpos, str_len as u32)?;
    } else {
        if str_len > (u16::MAX as usize) {
            return Err(ERR_STRING_TOO_LONG);
        }
        write_i16(dst, wpos, str_len as u16 as i16, dst_fmt)?;
    }
    if str_len > 0 {
        write_slice(dst, wpos, payload)?;
    }
    Ok(())
}

fn transcode_payload(
    tag_type: u8,
    src: &[u8],
    rpos: &mut usize,
    src_fmt: i32,
    dst: &mut Option<&mut [u8]>,
    wpos: &mut usize,
    dst_fmt: i32,
    depth: usize,
    max_depth: usize,
) -> Result<(), i32> {
    if depth > max_depth {
        return Err(ERR_DEPTH_EXCEEDED);
    }
    match tag_type {
        TAG_END => Ok(()),
        TAG_BYTE => {
            let b = read_u8(src, rpos)?;
            write_u8(dst, wpos, b)
        }
        TAG_SHORT => {
            let v = read_i16(src, rpos, src_fmt)?;
            write_i16(dst, wpos, v, dst_fmt)
        }
        TAG_INT => {
            let v = read_nbt_int(src, rpos, src_fmt)?;
            write_nbt_int(dst, wpos, v, dst_fmt)
        }
        TAG_LONG => {
            let v = read_nbt_long(src, rpos, src_fmt)?;
            write_nbt_long(dst, wpos, v, dst_fmt)
        }
        TAG_FLOAT => {
            let bits = read_fixed_u32(src, rpos, src_fmt)?;
            write_fixed_u32(dst, wpos, bits, dst_fmt)
        }
        TAG_DOUBLE => {
            let bits = read_fixed_u64(src, rpos, src_fmt)?;
            write_fixed_u64(dst, wpos, bits, dst_fmt)
        }
        TAG_BYTE_ARRAY => {
            let len = read_nbt_int(src, rpos, src_fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            if src.len().saturating_sub(*rpos) < len_u {
                return Err(ERR_CORRUPT_NBT);
            }
            let slice = &src[*rpos..*rpos + len_u];
            *rpos += len_u;
            write_nbt_int(dst, wpos, len, dst_fmt)?;
            if len_u > 0 {
                write_slice(dst, wpos, slice)?;
            }
            Ok(())
        }
        TAG_STRING => transcode_utf(src, rpos, src_fmt, dst, wpos, dst_fmt),
        TAG_LIST => {
            let elem_type = read_u8(src, rpos)?;
            if elem_type > TAG_LONG_ARRAY {
                return Err(ERR_CORRUPT_NBT);
            }
            let count = read_nbt_int(src, rpos, src_fmt)?;
            if count < 0 || (count > 0 && elem_type == TAG_END) {
                return Err(ERR_CORRUPT_NBT);
            }
            write_u8(dst, wpos, elem_type)?;
            write_nbt_int(dst, wpos, count, dst_fmt)?;
            for _ in 0..(count as usize) {
                transcode_payload(
                    elem_type,
                    src,
                    rpos,
                    src_fmt,
                    dst,
                    wpos,
                    dst_fmt,
                    depth + 1,
                    max_depth,
                )?;
            }
            Ok(())
        }
        TAG_COMPOUND => {
            loop {
                let child_type = read_u8(src, rpos)?;
                if child_type == TAG_END {
                    write_u8(dst, wpos, TAG_END)?;
                    break;
                }
                if child_type > TAG_LONG_ARRAY {
                    return Err(ERR_CORRUPT_NBT);
                }
                write_u8(dst, wpos, child_type)?;
                transcode_utf(src, rpos, src_fmt, dst, wpos, dst_fmt)?;
                transcode_payload(
                    child_type,
                    src,
                    rpos,
                    src_fmt,
                    dst,
                    wpos,
                    dst_fmt,
                    depth + 1,
                    max_depth,
                )?;
            }
            Ok(())
        }
        TAG_INT_ARRAY => {
            let len = read_nbt_int(src, rpos, src_fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            if !is_net_fmt(src_fmt) && src.len().saturating_sub(*rpos) < len_u.saturating_mul(4) {
                return Err(ERR_CORRUPT_NBT);
            }
            write_nbt_int(dst, wpos, len, dst_fmt)?;
            if len_u > 0 && !is_net_fmt(src_fmt) && !is_net_fmt(dst_fmt) && src_fmt == dst_fmt {
                let byte_len = len_u * 4;
                let slice = &src[*rpos..*rpos + byte_len];
                *rpos += byte_len;
                write_slice(dst, wpos, slice)?;
            } else {
                for _ in 0..len_u {
                    let v = read_nbt_int(src, rpos, src_fmt)?;
                    write_nbt_int(dst, wpos, v, dst_fmt)?;
                }
            }
            Ok(())
        }
        TAG_LONG_ARRAY => {
            let len = read_nbt_int(src, rpos, src_fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            if !is_net_fmt(src_fmt) && src.len().saturating_sub(*rpos) < len_u.saturating_mul(8) {
                return Err(ERR_CORRUPT_NBT);
            }
            write_nbt_int(dst, wpos, len, dst_fmt)?;
            if len_u > 0 && !is_net_fmt(src_fmt) && !is_net_fmt(dst_fmt) && src_fmt == dst_fmt {
                let byte_len = len_u * 8;
                let slice = &src[*rpos..*rpos + byte_len];
                *rpos += byte_len;
                write_slice(dst, wpos, slice)?;
            } else {
                for _ in 0..len_u {
                    let v = read_nbt_long(src, rpos, src_fmt)?;
                    write_nbt_long(dst, wpos, v, dst_fmt)?;
                }
            }
            Ok(())
        }
        _ => Err(ERR_CORRUPT_NBT),
    }
}

ffi_export! { -1;
/// Transcodes one or more concatenated named root NBT tags from `src_fmt` (`0=LE, 1=BE, 2=NETWORK`)
/// into `dst_fmt` (`0=LE, 1=BE, 2=NETWORK`) directly in binary with zero heap allocations.
///
/// - `allow_multi_root`: if `0`, transcodes a single named root tag and writes the consumed source
///   byte count into `*out_consumed_ptr` (if non-null). If non-zero, transcodes all concatenated
///   root `TAG_Compound` tags until `src_len` is exhausted (exact match for LevelDB tile/entity blobs
///   and `NetworkChunkSerializer.serializeEntities`).
/// - `max_depth`: maximum nesting depth (`1..=512`, matching `Tag.readNamedTag` / `NBTOutputStream`).
/// - When `dst_ptr` is null and `dst_cap == 0`, validates `src` and returns the exact output byte length!
///
/// Returns output byte length `>= 0`, or negative `ERR_*` status code.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_nbt_transcode(
    src_ptr: *const u8,
    src_len: i32,
    src_fmt: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
    dst_fmt: i32,
    allow_multi_root: i32,
    max_depth: i32,
    out_consumed_ptr: *mut i32,
) -> i32 {
    if src_len < 0
        || dst_cap < 0
        || !matches!(src_fmt, FMT_LE | FMT_BE | FMT_NETWORK | FMT_NETWORK_BE)
        || !matches!(dst_fmt, FMT_LE | FMT_BE | FMT_NETWORK | FMT_NETWORK_BE)
        || max_depth <= 0
        || max_depth > 512
        || (src_len > 0 && src_ptr.is_null())
        || (dst_cap > 0 && dst_ptr.is_null())
    {
        return ERR_INVALID_ARG;
    }
    if !dst_ptr.is_null() && !src_ptr.is_null() && (src_ptr as usize) == (dst_ptr as usize) {
        return ERR_INVALID_ARG;
    }
    if src_len == 0 {
        if !out_consumed_ptr.is_null() {
            unsafe {
                *out_consumed_ptr = 0;
            }
        }
        return if allow_multi_root != 0 { 0 } else { ERR_CORRUPT_NBT };
    }

    let src = unsafe { std::slice::from_raw_parts(src_ptr, src_len as usize) };
    let mut dst_opt = if dst_ptr.is_null() && dst_cap == 0 {
        None
    } else {
        Some(unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) })
    };

    let mut rpos = 0usize;
    let mut wpos = 0usize;
    let max_d = max_depth as usize;
    let multi = allow_multi_root != 0;

    loop {
        let root_type = match read_u8(src, &mut rpos) {
            Ok(t) => t,
            Err(e) => return e,
        };
        if root_type > TAG_LONG_ARRAY || (multi && root_type != TAG_COMPOUND) {
            return ERR_CORRUPT_NBT;
        }
        if let Err(e) = write_u8(&mut dst_opt, &mut wpos, root_type) {
            return e;
        }
        if root_type != TAG_END {
            if let Err(e) = transcode_utf(src, &mut rpos, src_fmt, &mut dst_opt, &mut wpos, dst_fmt) {
                return e;
            }
            if let Err(e) = transcode_payload(
                root_type,
                src,
                &mut rpos,
                src_fmt,
                &mut dst_opt,
                &mut wpos,
                dst_fmt,
                0,
                max_d,
            ) {
                return e;
            }
        }
        if !multi || rpos == src.len() {
            break;
        }
    }

    if !out_consumed_ptr.is_null() {
        unsafe {
            *out_consumed_ptr = rpos as i32;
        }
    }
    i32::try_from(wpos).unwrap_or(ERR_INSUFFICIENT_SPACE)
}
}

#[inline(always)]
fn emit_tape_node(
    tape: &mut [i64],
    node_cursor: &mut usize,
    max_nodes: usize,
    header: u64,
    payload: u64,
) -> Result<usize, i32> {
    let idx = *node_cursor;
    if idx >= max_nodes {
        return Err(ERR_INSUFFICIENT_SPACE);
    }
    let slot = idx * 2;
    unsafe {
        *tape.get_unchecked_mut(slot) = header as i64;
        *tape.get_unchecked_mut(slot + 1) = payload as i64;
    }
    *node_cursor = idx + 1;
    Ok(idx)
}

#[inline(always)]
fn parse_tape_utf(
    src: &[u8],
    rpos: &mut usize,
    fmt: i32,
    base_off: usize,
) -> Result<(u32, usize, bool), i32> {
    let str_len: usize = if is_net_fmt(fmt) {
        let raw = read_unsigned_varint(src, rpos)?;
        if raw > (i32::MAX as u64) {
            return Err(ERR_CORRUPT_NBT);
        }
        raw as usize
    } else {
        (read_i16(src, rpos, fmt)? as u16) as usize
    };
    if src.len().saturating_sub(*rpos) < str_len {
        return Err(ERR_CORRUPT_NBT);
    }
    let abs_off = (base_off + *rpos) as u32;
    let slice = &src[*rpos..*rpos + str_len];
    *rpos += str_len;
    let ascii = !slice.is_empty() && slice.is_ascii();
    Ok((abs_off, str_len, ascii))
}

#[allow(clippy::too_many_arguments)]
fn parse_tape_value(
    tag_type: u8,
    abs_name_off: u32,
    name_len: u16,
    mut flags: u64,
    src: &[u8],
    rpos: &mut usize,
    fmt: i32,
    base_off: usize,
    depth: usize,
    max_depth: usize,
    tape: &mut [i64],
    node_cursor: &mut usize,
    max_nodes: usize,
) -> Result<(), i32> {
    if depth > max_depth {
        return Err(ERR_DEPTH_EXCEEDED);
    }
    let mk_hdr = |f: u64| -> u64 {
        (tag_type as u64)
            | ((f & 0xFF) << 8)
            | ((name_len as u64) << 16)
            | ((abs_name_off as u64) << 32)
    };
    match tag_type {
        TAG_BYTE => {
            let b = read_u8(src, rpos)? as i8;
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), (b as i64) as u64)?;
            Ok(())
        }
        TAG_SHORT => {
            let v = read_i16(src, rpos, fmt)?;
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), (v as i64) as u64)?;
            Ok(())
        }
        TAG_INT => {
            let v = read_nbt_int(src, rpos, fmt)?;
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), (v as i64) as u64)?;
            Ok(())
        }
        TAG_LONG => {
            let v = read_nbt_long(src, rpos, fmt)?;
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), v as u64)?;
            Ok(())
        }
        TAG_FLOAT => {
            let bits = read_fixed_u32(src, rpos, fmt)?;
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), bits as u64)?;
            Ok(())
        }
        TAG_DOUBLE => {
            let bits = read_fixed_u64(src, rpos, fmt)?;
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), bits)?;
            Ok(())
        }
        TAG_BYTE_ARRAY => {
            let len = read_nbt_int(src, rpos, fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            if src.len().saturating_sub(*rpos) < len_u {
                return Err(ERR_CORRUPT_NBT);
            }
            let abs_off = (base_off + *rpos) as u32;
            *rpos += len_u;
            let payload = ((len as u32 as u64) << 32) | (abs_off as u64);
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), payload)?;
            Ok(())
        }
        TAG_STRING => {
            let (abs_off, str_len, str_ascii) = parse_tape_utf(src, rpos, fmt, base_off)?;
            if str_ascii {
                flags |= TAPE_FLAG_STR_ASCII;
            }
            let payload = ((str_len as u32 as u64) << 32) | (abs_off as u64);
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), payload)?;
            Ok(())
        }
        TAG_LIST => {
            let elem_type = read_u8(src, rpos)?;
            if elem_type > TAG_LONG_ARRAY {
                return Err(ERR_CORRUPT_NBT);
            }
            let count = read_nbt_int(src, rpos, fmt)?;
            if count < 0 || (count > 0 && elem_type == TAG_END) {
                return Err(ERR_CORRUPT_NBT);
            }
            let payload = (((elem_type as u64) & 0xFF) << 32) | (count as u32 as u64);
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), payload)?;
            for _ in 0..(count as usize) {
                parse_tape_value(
                    elem_type,
                    0,
                    0,
                    0,
                    src,
                    rpos,
                    fmt,
                    base_off,
                    depth + 1,
                    max_depth,
                    tape,
                    node_cursor,
                    max_nodes,
                )?;
            }
            Ok(())
        }
        TAG_COMPOUND => {
            let comp_idx = emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), 0)?;
            let mut child_count = 0u64;
            let mut key_bloom = 0u64;
            let mut may_have_dup = false;
            loop {
                let child_type = read_u8(src, rpos)?;
                if child_type == TAG_END {
                    emit_tape_node(tape, node_cursor, max_nodes, 0, 0)?;
                    break;
                }
                if child_type > TAG_LONG_ARRAY {
                    return Err(ERR_CORRUPT_NBT);
                }
                if depth + 1 > max_depth {
                    return Err(ERR_DEPTH_EXCEEDED);
                }
                let (c_name_off, c_name_len, c_name_ascii) =
                    parse_tape_utf(src, rpos, fmt, base_off)?;
                if c_name_len > (u16::MAX as usize) {
                    return Err(ERR_STRING_TOO_LONG);
                }
                let name_rel = (c_name_off as usize) - base_off;
                let mut h = 0x811c_9dc5u32;
                for &nb in &src[name_rel..name_rel + c_name_len] {
                    h ^= nb as u32;
                    h = h.wrapping_mul(0x0100_0193);
                }
                let bloom_bit = 1u64 << (((h ^ (h >> 16)) & 63) as u32);
                if (key_bloom & bloom_bit) != 0 {
                    may_have_dup = true;
                } else {
                    key_bloom |= bloom_bit;
                }
                let c_flags = if c_name_ascii { TAPE_FLAG_NAME_ASCII } else { 0 };
                parse_tape_value(
                    child_type,
                    c_name_off,
                    c_name_len as u16,
                    c_flags,
                    src,
                    rpos,
                    fmt,
                    base_off,
                    depth + 1,
                    max_depth,
                    tape,
                    node_cursor,
                    max_nodes,
                )?;
                child_count += 1;
            }
            unsafe {
                if may_have_dup {
                    *tape.get_unchecked_mut(comp_idx * 2) |=
                        ((TAPE_FLAG_COMPOUND_DUP_KEYS & 0xFF) << 8) as i64;
                }
                *tape.get_unchecked_mut(comp_idx * 2 + 1) = child_count as i64;
            }
            Ok(())
        }
        TAG_INT_ARRAY => {
            let len = read_nbt_int(src, rpos, fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            let abs_off = (base_off + *rpos) as u32;
            if is_net_fmt(fmt) {
                for _ in 0..len_u {
                    let _ = read_nbt_int(src, rpos, fmt)?;
                }
            } else {
                let byte_len = len_u.checked_mul(4).ok_or(ERR_CORRUPT_NBT)?;
                if src.len().saturating_sub(*rpos) < byte_len {
                    return Err(ERR_CORRUPT_NBT);
                }
                *rpos += byte_len;
            }
            let payload = ((len as u32 as u64) << 32) | (abs_off as u64);
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), payload)?;
            Ok(())
        }
        TAG_LONG_ARRAY => {
            let len = read_nbt_int(src, rpos, fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            let abs_off = (base_off + *rpos) as u32;
            if is_net_fmt(fmt) {
                for _ in 0..len_u {
                    let _ = read_nbt_long(src, rpos, fmt)?;
                }
            } else {
                let byte_len = len_u.checked_mul(8).ok_or(ERR_CORRUPT_NBT)?;
                if src.len().saturating_sub(*rpos) < byte_len {
                    return Err(ERR_CORRUPT_NBT);
                }
                *rpos += byte_len;
            }
            let payload = ((len as u32 as u64) << 32) | (abs_off as u64);
            emit_tape_node(tape, node_cursor, max_nodes, mk_hdr(flags), payload)?;
            Ok(())
        }
        _ => Err(ERR_CORRUPT_NBT),
    }
}

ffi_export! { -1;
/// Zero-copy single-pass binary NBT tape parser for `NBTIO.read`, `NBTIO.readAll`, and `NBTIO.readSlice`.
///
/// Validates structure & bounds across `FMT_LE` (`0`), `FMT_BE` (`1`), and `FMT_NETWORK` (`2`),
/// pre-decodes scalar endianness / ZigZag VarInts, flags 7-bit ASCII names/strings via SIMD
/// (`TAPE_FLAG_NAME_ASCII` / `TAPE_FLAG_STR_ASCII`) so Java constructs `ISO_8859_1` compact strings
/// directly, and patches every `TAG_Compound` entry with its exact child count so Java pre-sizes
/// `HashMap` with zero `resize()` churn.
///
/// Writes `out_meta2[0] = node_count` (`2 * i64` per node) and `out_meta2[1] = consumed_bytes`.
/// Returns parsed root `CompoundTag` count (`>= 0`), or negative `ERR_*` code on error / fallback.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_nbt_parse_tape_at(
    src_ptr: *const u8,
    src_off: i32,
    src_len: i32,
    fmt: i32,
    allow_multi_root: i32,
    max_depth: i32,
    out_tape_ptr: *mut i64,
    out_tape_cap_longs: i32,
    out_meta2_ptr: *mut i32,
) -> i32 {
    if src_off < 0
        || src_len < 0
        || !matches!(fmt, FMT_LE | FMT_BE | FMT_NETWORK | FMT_NETWORK_BE)
        || max_depth <= 0
        || max_depth > 512
        || out_tape_cap_longs < 0
        || out_meta2_ptr.is_null()
        || (src_len > 0 && src_ptr.is_null())
        || (out_tape_cap_longs > 0 && out_tape_ptr.is_null())
    {
        return ERR_INVALID_ARG;
    }
    let Some(end_off) = (src_off as usize).checked_add(src_len as usize) else {
        return ERR_INVALID_ARG;
    };
    if end_off > (i32::MAX as usize) {
        return ERR_INVALID_ARG;
    }
    if src_len == 0 {
        if allow_multi_root != 0 {
            unsafe {
                *out_meta2_ptr = 0;
                *out_meta2_ptr.add(1) = 0;
            }
            return 0;
        }
        return ERR_CORRUPT_NBT;
    }

    let base_off = src_off as usize;
    let src = unsafe { std::slice::from_raw_parts(src_ptr.add(base_off), src_len as usize) };
    let max_nodes = (out_tape_cap_longs as usize) >> 1;
    let tape = if out_tape_cap_longs == 0 {
        &mut [][..]
    } else {
        unsafe { std::slice::from_raw_parts_mut(out_tape_ptr, max_nodes * 2) }
    };

    let mut rpos = 0usize;
    let mut node_cursor = 0usize;
    let mut root_count = 0i32;
    let multi = allow_multi_root != 0;
    let max_d = max_depth as usize;

    loop {
        let root_type = match read_u8(src, &mut rpos) {
            Ok(t) => t,
            Err(e) => return e,
        };
        if root_type != TAG_COMPOUND {
            return if root_type <= TAG_LONG_ARRAY {
                ERR_NOT_COMPOUND_ROOT
            } else {
                ERR_CORRUPT_NBT
            };
        }
        let (r_name_off, r_name_len, r_name_ascii) =
            match parse_tape_utf(src, &mut rpos, fmt, base_off) {
                Ok(v) => v,
                Err(e) => return e,
            };
        if r_name_len > (u16::MAX as usize) {
            return ERR_STRING_TOO_LONG;
        }
        let r_flags = if r_name_ascii { TAPE_FLAG_NAME_ASCII } else { 0 };
        if let Err(e) = parse_tape_value(
            TAG_COMPOUND,
            r_name_off,
            r_name_len as u16,
            r_flags,
            src,
            &mut rpos,
            fmt,
            base_off,
            0,
            max_d,
            tape,
            &mut node_cursor,
            max_nodes,
        ) {
            return e;
        }
        root_count = root_count.saturating_add(1);
        if !multi || rpos == src.len() {
            break;
        }
    }

    unsafe {
        *out_meta2_ptr = node_cursor as i32;
        *out_meta2_ptr.add(1) = rpos as i32;
    }
    root_count
}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn transcode_all_12_tag_types_and_multi_root_across_le_be_network() {
        // Construct a rich Little-Endian root CompoundTag containing all tag types 1..=12 + nested compound & list!
        let mut le = Vec::<u8>::new();
        let push_name_le = |b: &mut Vec<u8>, s: &str| {
            b.extend_from_slice(&(s.len() as u16).to_le_bytes());
            b.extend_from_slice(s.as_bytes());
        };
        for tile_idx in 0..2i32 {
            le.push(TAG_COMPOUND);
            push_name_le(&mut le, "");

            // TAG_String "id" = "Chest"
            le.push(TAG_STRING);
            push_name_le(&mut le, "id");
            push_name_le(&mut le, "Chest");

            // TAG_Byte "b" = -5
            le.push(TAG_BYTE);
            push_name_le(&mut le, "b");
            le.push((-5i8) as u8);

            // TAG_Short "s" = -12345
            le.push(TAG_SHORT);
            push_name_le(&mut le, "s");
            le.extend_from_slice(&(-12345i16).to_le_bytes());

            // TAG_Int "x" = -1024 + tile_idx
            le.push(TAG_INT);
            push_name_le(&mut le, "x");
            le.extend_from_slice(&(-1024 + tile_idx).to_le_bytes());

            // TAG_Long "l" = -9876543210123
            le.push(TAG_LONG);
            push_name_le(&mut le, "l");
            le.extend_from_slice(&(-9876543210123i64).to_le_bytes());

            // TAG_Float "f" = 3.25
            le.push(TAG_FLOAT);
            push_name_le(&mut le, "f");
            le.extend_from_slice(&3.25f32.to_le_bytes());

            // TAG_Double "d" = -128.125
            le.push(TAG_DOUBLE);
            push_name_le(&mut le, "d");
            le.extend_from_slice(&(-128.125f64).to_le_bytes());

            // TAG_Byte_Array "ba" = [1, 2, 3, 255]
            le.push(TAG_BYTE_ARRAY);
            push_name_le(&mut le, "ba");
            le.extend_from_slice(&4i32.to_le_bytes());
            le.extend_from_slice(&[1, 2, 3, 255]);

            // TAG_Int_Array "ia" = [-1, 0, 100000]
            le.push(TAG_INT_ARRAY);
            push_name_le(&mut le, "ia");
            le.extend_from_slice(&3i32.to_le_bytes());
            for v in [-1i32, 0, 100000] {
                le.extend_from_slice(&v.to_le_bytes());
            }

            // TAG_Long_Array "la" = [i64::MIN, 42]
            le.push(TAG_LONG_ARRAY);
            push_name_le(&mut le, "la");
            le.extend_from_slice(&2i32.to_le_bytes());
            for v in [i64::MIN, 42i64] {
                le.extend_from_slice(&v.to_le_bytes());
            }

            // TAG_List "items" of 2 TAG_Compounds
            le.push(TAG_LIST);
            push_name_le(&mut le, "items");
            le.push(TAG_COMPOUND);
            le.extend_from_slice(&2i32.to_le_bytes());
            for slot in 0..2u8 {
                le.push(TAG_BYTE);
                push_name_le(&mut le, "Slot");
                le.push(slot);
                le.push(TAG_END);
            }

            le.push(TAG_END);
        }

        // Measure LE -> NETWORK exact size first (dst_ptr = null, dst_cap = 0)
        let mut consumed = 0i32;
        let measured_net_len = unsafe {
            nukkit_nbt_transcode(
                le.as_ptr(),
                le.len() as i32,
                FMT_LE,
                std::ptr::null_mut(),
                0,
                FMT_NETWORK,
                1,
                16,
                &mut consumed,
            )
        };
        assert!(measured_net_len > 0);
        assert_eq!(consumed as usize, le.len());

        let mut net_buf = vec![0u8; measured_net_len as usize];
        let written_net = unsafe {
            nukkit_nbt_transcode(
                le.as_ptr(),
                le.len() as i32,
                FMT_LE,
                net_buf.as_mut_ptr(),
                net_buf.len() as i32,
                FMT_NETWORK,
                1,
                16,
                std::ptr::null_mut(),
            )
        };
        assert_eq!(written_net, measured_net_len);

        // Transcode NETWORK -> BE -> LE and verify 100% byte-for-byte identity with original `le`!
        let mut be_buf = vec![0u8; le.len() * 2];
        let be_len = unsafe {
            nukkit_nbt_transcode(
                net_buf.as_ptr(),
                written_net,
                FMT_NETWORK,
                be_buf.as_mut_ptr(),
                be_buf.len() as i32,
                FMT_BE,
                1,
                16,
                std::ptr::null_mut(),
            )
        };
        assert_eq!(be_len as usize, le.len());

        let mut roundtrip_le = vec![0u8; le.len()];
        let rt_len = unsafe {
            nukkit_nbt_transcode(
                be_buf.as_ptr(),
                be_len,
                FMT_BE,
                roundtrip_le.as_mut_ptr(),
                roundtrip_le.len() as i32,
                FMT_LE,
                1,
                16,
                std::ptr::null_mut(),
            )
        };
        assert_eq!(rt_len as usize, le.len());
        assert_eq!(roundtrip_le, le);

        // Truncated input must return ERR_CORRUPT_NBT
        let bad = unsafe {
            nukkit_nbt_transcode(
                le.as_ptr(),
                (le.len() - 3) as i32,
                FMT_LE,
                std::ptr::null_mut(),
                0,
                FMT_NETWORK,
                1,
                16,
                std::ptr::null_mut(),
            )
        };
        assert_eq!(bad, ERR_CORRUPT_NBT);

        // Verify `nukkit_nbt_parse_tape_at` at non-zero offset across LE, BE, and NETWORK
        let prefix = 19usize;
        for &(fmt, data) in &[
            (FMT_LE, le.as_slice()),
            (FMT_BE, &be_buf[..be_len as usize]),
            (FMT_NETWORK, &net_buf[..written_net as usize]),
        ] {
            let mut padded = vec![0xAAu8; prefix];
            padded.extend_from_slice(data);
            padded.extend_from_slice(&[0xBBu8; 7]);

            let mut tape = vec![0i64; 512];
            let mut meta2 = [0i32; 2];
            let roots = unsafe {
                nukkit_nbt_parse_tape_at(
                    padded.as_ptr(),
                    prefix as i32,
                    data.len() as i32,
                    fmt,
                    1,
                    32,
                    tape.as_mut_ptr(),
                    tape.len() as i32,
                    meta2.as_mut_ptr(),
                )
            };
            assert_eq!(roots, 2, "fmt={fmt}");
            assert_eq!(meta2[1] as usize, data.len(), "fmt={fmt}");
            let nodes = meta2[0] as usize;
            assert!(nodes > 20, "fmt={fmt}");

            // Root 0 is TAG_COMPOUND with 11 direct children ("id","b","s","x","l","f","d","ba","ia","la","items")
            let h0 = tape[0] as u64;
            assert_eq!((h0 & 0xFF) as u8, TAG_COMPOUND);
            assert_eq!(tape[1], 11, "exact child count for root compound fmt={fmt}");

            // Child 0 is TAG_STRING "id" = "Chest" (both ASCII!)
            let h1 = tape[2] as u64;
            assert_eq!((h1 & 0xFF) as u8, TAG_STRING);
            assert_eq!(
                (h1 >> 8) & 0xFF,
                TAPE_FLAG_NAME_ASCII | TAPE_FLAG_STR_ASCII,
                "fmt={fmt}"
            );
            let name_len = ((h1 >> 16) & 0xFFFF) as usize;
            let name_off = (h1 >> 32) as usize;
            assert_eq!(&padded[name_off..name_off + name_len], b"id");
            let str_payload = tape[3] as u64;
            let str_len = (str_payload >> 32) as usize;
            let str_off = (str_payload & 0xFFFF_FFFF) as usize;
            assert_eq!(&padded[str_off..str_off + str_len], b"Chest");

            // Child 1 is TAG_BYTE "b" = -5
            assert_eq!((tape[4] as u64 & 0xFF) as u8, TAG_BYTE);
            assert_eq!(tape[5], -5);
            // Child 2 is TAG_SHORT "s" = -12345
            assert_eq!((tape[6] as u64 & 0xFF) as u8, TAG_SHORT);
            assert_eq!(tape[7], -12345);
            // Child 3 is TAG_INT "x" = -1024
            assert_eq!((tape[8] as u64 & 0xFF) as u8, TAG_INT);
            assert_eq!(tape[9], -1024);
            // Child 4 is TAG_LONG "l" = -9876543210123
            assert_eq!((tape[10] as u64 & 0xFF) as u8, TAG_LONG);
            assert_eq!(tape[11], -9876543210123i64);
            // Child 5 is TAG_FLOAT "f" = 3.25
            assert_eq!(f32::from_bits(tape[13] as u32), 3.25f32);
            // Child 6 is TAG_DOUBLE "d" = -128.125
            assert_eq!(f64::from_bits(tape[15] as u64), -128.125f64);

            // Insufficient tape capacity returns ERR_INSUFFICIENT_SPACE (-2)
            let mut tiny_tape = [0i64; 8];
            let rc_small = unsafe {
                nukkit_nbt_parse_tape_at(
                    padded.as_ptr(),
                    prefix as i32,
                    data.len() as i32,
                    fmt,
                    1,
                    32,
                    tiny_tape.as_mut_ptr(),
                    8,
                    meta2.as_mut_ptr(),
                )
            };
            assert_eq!(rc_small, ERR_INSUFFICIENT_SPACE);
        }

        // Non-ASCII UTF-8 string must clear TAPE_FLAG_STR_ASCII while ASCII name keeps TAPE_FLAG_NAME_ASCII
        let mut utf_nbt = Vec::<u8>::new();
        utf_nbt.push(TAG_COMPOUND);
        push_name_le(&mut utf_nbt, "");
        utf_nbt.push(TAG_STRING);
        push_name_le(&mut utf_nbt, "CustomName");
        push_name_le(&mut utf_nbt, "Снежинка");
        utf_nbt.push(TAG_END);
        let mut utf_tape = [0i64; 16];
        let mut utf_meta = [0i32; 2];
        assert_eq!(
            unsafe {
                nukkit_nbt_parse_tape_at(
                    utf_nbt.as_ptr(),
                    0,
                    utf_nbt.len() as i32,
                    FMT_LE,
                    0,
                    16,
                    utf_tape.as_mut_ptr(),
                    16,
                    utf_meta.as_mut_ptr(),
                )
            },
            1
        );
        let flags_cn = ((utf_tape[2] as u64) >> 8) & 0xFF;
        assert_eq!(flags_cn, TAPE_FLAG_NAME_ASCII);

        // Non-canonical 5-byte VarInt with overflow bits (80 80 80 80 10) must reject to trigger Java fallback
        let bad_varint = [0x0Au8, 0x00, 0x03, 0x01, b'x', 0x80, 0x80, 0x80, 0x80, 0x10, 0x00];
        assert_eq!(
            unsafe {
                nukkit_nbt_parse_tape_at(
                    bad_varint.as_ptr(),
                    0,
                    bad_varint.len() as i32,
                    FMT_NETWORK,
                    0,
                    16,
                    utf_tape.as_mut_ptr(),
                    16,
                    utf_meta.as_mut_ptr(),
                )
            },
            ERR_CORRUPT_NBT
        );

        // Duplicate compound keys must flag TAPE_FLAG_COMPOUND_DUP_KEYS on the enclosing compound node
        let mut dup_nbt = Vec::<u8>::new();
        dup_nbt.push(TAG_COMPOUND);
        push_name_le(&mut dup_nbt, "");
        dup_nbt.push(TAG_BYTE);
        push_name_le(&mut dup_nbt, "a");
        dup_nbt.push(1);
        dup_nbt.push(TAG_BYTE);
        push_name_le(&mut dup_nbt, "a");
        dup_nbt.push(2);
        dup_nbt.push(TAG_END);
        assert_eq!(
            unsafe {
                nukkit_nbt_parse_tape_at(
                    dup_nbt.as_ptr(),
                    0,
                    dup_nbt.len() as i32,
                    FMT_LE,
                    0,
                    16,
                    utf_tape.as_mut_ptr(),
                    16,
                    utf_meta.as_mut_ptr(),
                )
            },
            1
        );
        let root_flags = ((utf_tape[0] as u64) >> 8) & 0xFF;
        assert_ne!(root_flags & TAPE_FLAG_COMPOUND_DUP_KEYS, 0);
    }
}
