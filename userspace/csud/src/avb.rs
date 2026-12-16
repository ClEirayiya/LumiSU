//! AVB (Android Verified Boot) metadata reader.
//!
//! A partition the vendor ships through `avbtool` carries a description of its
//! own contents: either an `AVBf` footer in the last 64 bytes pointing at an `AVB0`
//! vbmeta block, or - for the `vbmeta` partitions themselves - the `AVB0` block at
//! offset zero.  The descriptor list inside that block holds the salt and image size of
//! a sha256 over the whole image (a `HASH` descriptor) or the root of its dm-verity
//! tree (a `HASHTREE` descriptor).  Both cover the entire partition, which is what makes
//! them a usable reference: the old first-and-last-megabyte sample could not see the
//! middle of an image, and it sampled partitions that the vendor rewrites on every boot.
//!
//! Nothing here verifies a signature: the goal is a stable identity for the bytes on the
//! disk, not a boot decision.  An absent or malformed block simply yields `None`.

use anyhow::{Context, Result};
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};

/// The `AVBf` footer is always the last 64 bytes of a boot-style image.
const FOOTER_SIZE: u64 = 64;
/// `AvbVBMetaHeader` is 256 bytes.
const VBMETA_HEADER_SIZE: usize = 256;
/// `AvbHashDescriptor` and `AvbHashtreeDescriptor` carry a 60-byte reserved tail
/// since AVB 1.1; every image built by avbtool 1.2 or newer has it.
const DESCRIPTOR_RESERVED: usize = 60;
/// A sane upper bound for a vbmeta block; anything larger is a misread footer.
const MAX_VBMETA_SIZE: u64 = 4 * 1024 * 1024;
/// Hashing the image itself is only worth it on boot-sized partitions.  Above this the
/// stored descriptor digest is used instead and the boot path stays fast.
const MAX_CONTENT_DIGEST: u64 = 32 * 1024 * 1024;

const FOOTER_MAGIC: &[u8; 4] = b"AVBf";
const VBMETA_MAGIC: &[u8; 4] = b"AVB0";

/// Which piece of AVB metadata a digest came from.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    /// `HASH` descriptor: sha256 over the whole image.
    Hash,
    /// `HASHTREE` descriptor: the dm-verity root digest.
    Hashtree,
    /// A vbmeta partition: sha256 over the vbmeta block itself.
    Vbmeta,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Hash => "avb-hash",
            Self::Hashtree => "avb-hashtree",
            Self::Vbmeta => "vbmeta",
        }
    }
}

/// The identity the vendor gave a partition.
pub struct Reference {
    pub kind: Kind,
    /// The digest stored in the descriptor (or computed from the block for vbmeta).
    pub digest: String,
    /// `HASH` descriptors only: the number of bytes the digest covers.
    pub image_size: Option<u64>,
    /// `HASH` descriptors only: the salt prepended before hashing.
    pub salt: Option<Vec<u8>>,
}

fn be32(buf: &[u8], off: usize) -> Result<u32> {
    let bytes = buf.get(off..off + 4).context("truncated AVB structure")?;
    Ok(u32::from_be_bytes(bytes.try_into().expect("four bytes")))
}

fn be64(buf: &[u8], off: usize) -> Result<u64> {
    let bytes = buf.get(off..off + 8).context("truncated AVB structure")?;
    Ok(u64::from_be_bytes(bytes.try_into().expect("eight bytes")))
}

/// Read the AVB reference of `path`; `size` is its length and `partition` the
/// by-name label (the descriptor may drop the `_a` / `_b` slot suffix).
pub fn read_reference(file: &mut File, size: u64, partition: &str) -> Result<Option<Reference>> {
    if size < FOOTER_SIZE {
        return Ok(None);
    }
    let mut footer = [0u8; FOOTER_SIZE as usize];
    file.seek(SeekFrom::Start(size - FOOTER_SIZE))?;
    file.read_exact(&mut footer)?;
    if &footer[..4] == FOOTER_MAGIC {
        return read_footer(file, size, &footer, partition);
    }
    // A vbmeta partition has no footer: the AVB0 block is the whole content, and the
    // block itself - not a descriptor inside it - is what the vendor signed.
    if !partition.starts_with("vbmeta") {
        return Ok(None);
    }
    let Some(block) = read_vbmeta(file, 0, size)? else {
        return Ok(None);
    };
    Ok(self_reference(&block))
}

/// Recompute the `HASH` descriptor digest over the bytes the descriptor covers.
///
/// The stored digest of a partition we patched ourselves no longer matches its contents
/// (the boot image was rewritten without regenerating vbmeta), so the baseline has to
/// remember the recomputed value - otherwise our own flash would look like tampering on
/// the very next boot, which is the bug this file exists to fix.
pub fn content_digest(file: &mut File, size: u64, reference: &Reference) -> Result<Option<String>> {
    if reference.kind != Kind::Hash {
        return Ok(None);
    }
    let (Some(image_size), Some(salt)) = (reference.image_size, reference.salt.as_deref()) else {
        return Ok(None);
    };
    if image_size == 0 || image_size > MAX_CONTENT_DIGEST || image_size > size {
        return Ok(None);
    }
    let image_size = usize::try_from(image_size).context("image too large")?;
    let mut data = vec![0u8; salt.len() + image_size];
    data[..salt.len()].copy_from_slice(salt);
    file.seek(SeekFrom::Start(0))?;
    file.read_exact(&mut data[salt.len()..])?;
    Ok(Some(sha256::digest(&data)))
}

fn read_footer(
    file: &mut File,
    size: u64,
    footer: &[u8; FOOTER_SIZE as usize],
    partition: &str,
) -> Result<Option<Reference>> {
    if be32(footer, 4)? != 1 {
        return Ok(None);
    }
    let vbmeta_offset = be64(footer, 20)?;
    let vbmeta_size = be64(footer, 28)?;
    if vbmeta_size < VBMETA_HEADER_SIZE as u64 || vbmeta_size > MAX_VBMETA_SIZE {
        return Ok(None);
    }
    if vbmeta_offset
        .checked_add(vbmeta_size)
        .is_none_or(|end| end > size)
    {
        return Ok(None);
    }
    let Some(block) = read_vbmeta(file, vbmeta_offset, size)? else {
        return Ok(None);
    };
    Ok(descriptor_reference(&block, partition).or_else(|| self_reference(&block)))
}

fn read_vbmeta(file: &mut File, offset: u64, size: u64) -> Result<Option<Vec<u8>>> {
    if offset
        .checked_add(VBMETA_HEADER_SIZE as u64)
        .is_none_or(|end| end > size)
    {
        return Ok(None);
    }
    let mut header = [0u8; VBMETA_HEADER_SIZE];
    file.seek(SeekFrom::Start(offset))?;
    file.read_exact(&mut header)?;
    if &header[..4] != VBMETA_MAGIC || be32(&header, 4)? != 1 {
        return Ok(None);
    }
    let total = VBMETA_HEADER_SIZE as u64 + be64(&header, 12)? + be64(&header, 20)?;
    if total > MAX_VBMETA_SIZE || offset.checked_add(total).is_none_or(|end| end > size) {
        return Ok(None);
    }
    let mut block = vec![0u8; total as usize];
    block[..VBMETA_HEADER_SIZE].copy_from_slice(&header);
    file.read_exact(&mut block[VBMETA_HEADER_SIZE..])?;
    Ok(Some(block))
}

/// Walk the descriptor list and return the reference of `partition`.
fn descriptor_reference(block: &[u8], partition: &str) -> Option<Reference> {
    let auth = be64(block, 12).ok()? as usize;
    let desc_offset = be64(block, 96).ok()? as usize;
    let desc_size = be64(block, 104).ok()? as usize;
    let start = VBMETA_HEADER_SIZE
        .checked_add(auth)?
        .checked_add(desc_offset)?;
    let end = start.checked_add(desc_size)?;
    if end > block.len() {
        return None;
    }
    let bare = partition
        .strip_suffix("_a")
        .or_else(|| partition.strip_suffix("_b"))
        .unwrap_or(partition);
    let mut fallback: Option<Reference> = None;
    let mut candidates = 0usize;
    let mut pos = start;
    while pos + 16 <= end {
        let tag = be64(block, pos).ok()?;
        let body_size = usize::try_from(be64(block, pos + 8).ok()?).ok()?;
        let body = pos + 16;
        let next = body.checked_add(body_size)?.checked_add(7)? & !7;
        if next > end {
            break;
        }
        match tag {
            2 => {
                let image_size = be64(block, body).ok()?;
                let name_len = be32(block, body + 40).ok()? as usize;
                let salt_len = be32(block, body + 44).ok()? as usize;
                let digest_len = be32(block, body + 48).ok()? as usize;
                let name_at = body + 56 + DESCRIPTOR_RESERVED;
                let name = block.get(name_at..name_at + name_len)?;
                let salt = block.get(name_at + name_len..name_at + name_len + salt_len)?;
                let digest = block.get(
                    name_at + name_len + salt_len..name_at + name_len + salt_len + digest_len,
                )?;
                let reference = Reference {
                    kind: Kind::Hash,
                    digest: hex(digest),
                    image_size: Some(image_size),
                    salt: Some(salt.to_vec()),
                };
                if name == partition.as_bytes() || name == bare.as_bytes() {
                    return Some(reference);
                }
                candidates += 1;
                fallback.get_or_insert(reference);
            }
            1 => {
                let name_len = be32(block, body + 88).ok()? as usize;
                let root_len = be32(block, body + 96).ok()? as usize;
                let name_at = body + 104 + DESCRIPTOR_RESERVED;
                let name = block.get(name_at..name_at + name_len)?;
                let salt_start = name_at + name_len + be32(block, body + 92).ok()? as usize;
                let root = block.get(salt_start..salt_start + root_len)?;
                let reference = Reference {
                    kind: Kind::Hashtree,
                    digest: hex(root),
                    image_size: None,
                    salt: None,
                };
                if name == partition.as_bytes() || name == bare.as_bytes() {
                    return Some(reference);
                }
                candidates += 1;
                fallback.get_or_insert(reference);
            }
            _ => {}
        }
        pos = next;
    }
    // A single descriptor that did not name its partition still describes this image:
    // accept it only when there is no ambiguity about which one it is.
    if candidates == 1 { fallback } else { None }
}

/// A vbmeta partition is its own reference: hash the block the vendor signed.
fn self_reference(block: &[u8]) -> Option<Reference> {
    Some(Reference {
        kind: Kind::Vbmeta,
        digest: sha256::digest(block),
        image_size: None,
        salt: None,
    })
}

fn hex(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        use std::fmt::Write as _;
        let _ = write!(out, "{byte:02x}");
    }
    out
}
