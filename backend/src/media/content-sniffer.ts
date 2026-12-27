import { MessageKind } from '@prisma/client';

/** Largest file accepted by the media endpoint (25 MiB). */
export const MAX_MEDIA_BYTES = 25 * 1024 * 1024;

export interface SniffedMedia {
  kind: MessageKind;
  contentType: string;
  extension: string;
}

function startsWith(buffer: Buffer, bytes: number[], offset = 0): boolean {
  if (buffer.length < offset + bytes.length) return false;
  for (let i = 0; i < bytes.length; i += 1) {
    if (buffer[offset + i] !== bytes[i]) return false;
  }
  return true;
}

function ascii(buffer: Buffer, start: number, end: number): string {
  return buffer.length >= end ? buffer.subarray(start, end).toString('ascii') : '';
}

interface Mp4Box {
  type: string;
  start: number;
  size: number;
  headerSize: number;
  contentStart: number;
  contentEnd: number;
}

/** Reads an MP4 box at the given offset. Returns the box, or null when malformed/truncated. */
function readBox(buffer: Buffer, offset: number, limit: number): Mp4Box | null {
  if (offset + 8 > limit) return null;
  const size = buffer.readUInt32BE(offset);
  const type = ascii(buffer, offset + 4, offset + 8);
  if (!/^[A-Za-z0-9 ]{4}$/.test(type)) return null;

  let headerSize = 8;
  let effectiveSize = size;
  if (size === 1) {
    if (offset + 16 > limit) return null;
    const big = buffer.readBigUInt64BE(offset + 8);
    if (big > BigInt(limit)) return null;
    effectiveSize = Number(big);
    headerSize = 16;
    if (effectiveSize < 16) return null;
  } else if (size === 0) {
    effectiveSize = limit - offset;
    if (effectiveSize < 8) return null;
  } else {
    if (size < 8) return null;
  }

  if (effectiveSize < headerSize) return null;
  if (offset + effectiveSize > limit) return null;
  const contentStart = offset + headerSize;
  const contentEnd = offset + effectiveSize;
  if (contentStart > contentEnd) return null;
  return { type, start: offset, size: effectiveSize, headerSize, contentStart, contentEnd };
}

/** Parses all top-level MP4 boxes. Returns null if the structure is malformed or truncated. */
function parseTopLevelBoxes(buffer: Buffer): Mp4Box[] | null {
  const boxes: Mp4Box[] = [];
  let offset = 0;
  const limit = buffer.length;
  if (limit === 0) return null;
  while (offset < limit) {
    const box = readBox(buffer, offset, limit);
    if (!box) return null;
    boxes.push(box);
    offset = box.contentEnd;
  }
  if (offset !== limit) return null;
  return boxes;
}

/** Inspects a single trak box. Returns whether it contains video/audio handlers. */
function inspectTrak(
  buffer: Buffer,
  trakBox: Mp4Box
): { hasVideo: boolean; hasAudio: boolean; ok: boolean } {
  const result = { hasVideo: false, hasAudio: false, ok: true };
  const trakEnd = trakBox.contentEnd;

  // Parse trak children; require full consumption.
  let offset = trakBox.contentStart;
  let mdiaBox: Mp4Box | null = null;
  let mdiaCount = 0;
  while (offset < trakEnd) {
    const child = readBox(buffer, offset, trakEnd);
    if (!child) {
      result.ok = false;
      return result;
    }
    if (child.type === 'mdia') {
      mdiaCount += 1;
      if (mdiaCount > 1) {
        result.ok = false;
        return result;
      }
      mdiaBox = child;
    }
    offset = child.contentEnd;
    if (offset > trakEnd) {
      result.ok = false;
      return result;
    }
  }
  if (offset !== trakEnd) {
    result.ok = false;
    return result;
  }
  if (!mdiaBox) {
    result.ok = false;
    return result;
  }

  // Parse mdia children; require full consumption.
  const mdiaEnd = mdiaBox.contentEnd;
  let hOffset = mdiaBox.contentStart;
  let hdlrBox: Mp4Box | null = null;
  let hdlrCount = 0;
  while (hOffset < mdiaEnd) {
    const child = readBox(buffer, hOffset, mdiaEnd);
    if (!child) {
      result.ok = false;
      return result;
    }
    if (child.type === 'hdlr') {
      hdlrCount += 1;
      if (hdlrCount > 1) {
        result.ok = false;
        return result;
      }
      hdlrBox = child;
    }
    hOffset = child.contentEnd;
    if (hOffset > mdiaEnd) {
      result.ok = false;
      return result;
    }
  }
  if (hOffset !== mdiaEnd) {
    result.ok = false;
    return result;
  }
  if (!hdlrBox) {
    result.ok = false;
    return result;
  }

  // hdlr content: version(1)+flags(3), pre_defined(4), handler_type(4)
  const handlerOffset = hdlrBox.contentStart + 8;
  if (handlerOffset + 4 > hdlrBox.contentEnd) {
    result.ok = false;
    return result;
  }
  const handlerType = ascii(buffer, handlerOffset, handlerOffset + 4);
  if (handlerType === 'vide') result.hasVideo = true;
  else if (handlerType === 'soun') result.hasAudio = true;
  return result;
}

/** Walks the moov tree to find handler types for each track. */
function inspectTracks(
  buffer: Buffer,
  moov: Mp4Box
): { hasVideo: boolean; hasAudio: boolean; ok: boolean } {
  const result = { hasVideo: false, hasAudio: false, ok: true };
  const moovEnd = moov.contentEnd;

  let offset = moov.contentStart;
  while (offset < moovEnd) {
    const child = readBox(buffer, offset, moovEnd);
    if (!child) {
      result.ok = false;
      return result;
    }
    if (child.type === 'trak') {
      const trakResult = inspectTrak(buffer, child);
      if (!trakResult.ok) {
        result.ok = false;
        return result;
      }
      if (trakResult.hasVideo) result.hasVideo = true;
      if (trakResult.hasAudio) result.hasAudio = true;
    }
    offset = child.contentEnd;
    if (offset > moovEnd) {
      result.ok = false;
      return result;
    }
  }
  if (offset !== moovEnd) {
    result.ok = false;
    return result;
  }
  return result;
}

export function sniffContent(buffer: Buffer): SniffedMedia | null {
  if (buffer.length === 0) return null;

  if (startsWith(buffer, [0xff, 0xd8, 0xff])) {
    return { kind: 'IMAGE', contentType: 'image/jpeg', extension: 'jpg' };
  }
  if (startsWith(buffer, [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) {
    return { kind: 'IMAGE', contentType: 'image/png', extension: 'png' };
  }
  const gif = ascii(buffer, 0, 6);
  if (gif === 'GIF87a' || gif === 'GIF89a') {
    return { kind: 'IMAGE', contentType: 'image/gif', extension: 'gif' };
  }
  if (ascii(buffer, 0, 4) === 'RIFF' && ascii(buffer, 8, 12) === 'WEBP') {
    return { kind: 'IMAGE', contentType: 'image/webp', extension: 'webp' };
  }
  if (ascii(buffer, 0, 5) === '%PDF-') {
    return { kind: 'FILE', contentType: 'application/pdf', extension: 'pdf' };
  }
  if (ascii(buffer, 0, 4) === 'OggS') {
    return { kind: 'AUDIO', contentType: 'audio/ogg', extension: 'ogg' };
  }
  if (ascii(buffer, 0, 4) === 'fLaC') {
    return { kind: 'AUDIO', contentType: 'audio/flac', extension: 'flac' };
  }
  if (startsWith(buffer, [0x1a, 0x45, 0xdf, 0xa3])) {
    return { kind: 'AUDIO', contentType: 'audio/webm', extension: 'webm' };
  }
  if (ascii(buffer, 0, 3) === 'ID3' || startsWith(buffer, [0xff, 0xfb]) || startsWith(buffer, [0xff, 0xf3])) {
    return { kind: 'AUDIO', contentType: 'audio/mpeg', extension: 'mp3' };
  }

  // MP4 box analysis
  if (ascii(buffer, 4, 8) === 'ftyp') {
    const boxes = parseTopLevelBoxes(buffer);
    if (!boxes) return null;
    if (boxes.length === 0 || boxes[0].type !== 'ftyp') return null;
    // ftyp payload: major brand (4) + minor version (4)
    if (boxes[0].contentEnd - boxes[0].contentStart < 8) return null;
    const majorBrand = ascii(buffer, boxes[0].contentStart, boxes[0].contentStart + 4);
    if (!/^[A-Za-z0-9 ]{4}$/.test(majorBrand)) return null;
    const moovBoxes = boxes.filter((b) => b.type === 'moov');
    if (moovBoxes.length !== 1) return null;
    const moov = moovBoxes[0];
    if (!moov) return null;
    const { hasVideo, hasAudio, ok } = inspectTracks(buffer, moov);
    if (!ok) return null;
    if (hasVideo) {
      return { kind: 'VIDEO', contentType: 'video/mp4', extension: 'mp4' };
    }
    if (hasAudio) {
      return { kind: 'AUDIO', contentType: 'audio/mp4', extension: 'm4a' };
    }
    return null;
  }

  return null;
}

/** Keeps a printable base name for display. The path is never used for storage. */
export function sanitizeFileName(name: string | undefined, fallback: string): string {
  if (!name) return fallback;
  const base = name.split(/[\\/]/).pop() ?? '';
  const cleaned = base
    .replace(/[\u0000-\u001f\u007f]/g, '')
    .replace(/[^A-Za-z0-9._ -]/g, '_')
    .replace(/^\.+/, '')
    .trim()
    .slice(0, 100);
  return cleaned.length > 0 ? cleaned : fallback;
}
