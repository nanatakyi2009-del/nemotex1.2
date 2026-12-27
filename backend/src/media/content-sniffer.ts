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

/** Reads an MP4 box at the given offset. Returns the box type, size and content start, or null. */
function readBox(buffer: Buffer, offset: number, limit: number): { type: string; size: number; contentStart: number } | null {
  if (offset + 8 > limit) return null;
  const size = buffer.readUInt32BE(offset);
  const type = ascii(buffer, offset + 4, offset + 8);
  let contentStart = offset + 8;
  let effectiveSize = size;

  if (size === 1) {
    // 8-byte extended size follows
    if (offset + 16 > limit) return null;
    // Use safe conversion; box sizes should be reasonable
    effectiveSize = Number(buffer.readBigUInt64BE(offset + 8));
    contentStart = offset + 16;
  } else if (size === 0) {
    // Box extends to end of data
    effectiveSize = limit - offset;
  }

  if (effectiveSize < contentStart - offset || offset + effectiveSize > limit) return null;
  return { type, size: effectiveSize, contentStart };
}

/** Collects all top-level MP4 boxes from the buffer. */
function collectBoxes(buffer: Buffer): Array<{ type: string; start: number; size: number }> {
  const boxes: Array<{ type: string; start: number; size: number }> = [];
  let offset = 0;
  while (offset < buffer.length) {
    const box = readBox(buffer, offset, buffer.length);
    if (!box) break;
    boxes.push({ type: box.type, start: offset, size: box.size });
    offset += box.size;
    // size 0 means box extends to end; stop after one
    if (box.size === 0) break;
  }
  return boxes;
}

/** Finds a child box of a given type within a parent box's content range. */
function findChildBox(
  buffer: Buffer,
  parentStart: number,
  parentEnd: number,
  targetType: string
): { start: number; size: number } | null {
  let offset = parentStart;
  const limit = parentEnd;
  while (offset + 8 <= limit) {
    const box = readBox(buffer, offset, limit);
    if (!box) break;
    if (box.type === targetType) return { start: box.contentStart, size: box.size };
    offset += box.size;
    if (box.size === 0) break;
  }
  return null;
}

/** Walks the moov tree to find handler types for each track.
 *  Returns an object: { hasVideo: boolean, hasAudio: boolean }.
 *  Only examines the first video/audio handler found per category. */
function inspectTracks(buffer: Buffer, moovStart: number, moovEnd: number): { hasVideo: boolean; hasAudio: boolean } {
  const result = { hasVideo: false, hasAudio: false };

  // moovStart is the box start (size+type). Content starts 8 bytes later.
  const contentStart = moovStart + 8;
  const contentEnd = moovEnd;

  let offset = contentStart;
  while (offset + 8 <= contentEnd) {
    const trakBox = readBox(buffer, offset, contentEnd);
    if (!trakBox) break;
    if (trakBox.type !== 'trak') {
      offset += trakBox.size;
      if (trakBox.size === 0) break;
      continue;
    }
    const trakEnd = offset + trakBox.size;
    // Within trak, find mdia then hdlr
    let innerOffset = offset + 8; // trak content start
    let mdiaStart: number | null = null;
    let mdiaEnd: number | null = null;
    while (innerOffset + 8 <= trakEnd) {
      const innerBox = readBox(buffer, innerOffset, trakEnd);
      if (!innerBox) break;
      if (innerBox.type === 'mdia') {
        mdiaStart = innerBox.contentStart;
        mdiaEnd = innerBox.contentStart + (innerBox.size - 8);
        break;
      }
      innerOffset += innerBox.size;
      if (innerBox.size === 0) break;
    }
    if (mdiaStart !== null && mdiaEnd !== null) {
      let hdlrOffset = mdiaStart;
      while (hdlrOffset + 8 <= mdiaEnd) {
        const hdlrBox = readBox(buffer, hdlrOffset, mdiaEnd);
        if (!hdlrBox) break;
        if (hdlrBox.type === 'hdlr') {
          // hdlr content: version(1) flags(3) pre_defined(4) handler_type(4)
          const handlerOffset = hdlrBox.contentStart + 8; // 4 version/flags + 4 pre_defined
          if (handlerOffset + 4 <= hdlrBox.contentStart + (hdlrBox.size - 8)) {
            const handlerType = ascii(buffer, handlerOffset, handlerOffset + 4);
            if (handlerType === 'vide') result.hasVideo = true;
            else if (handlerType === 'soun') result.hasAudio = true;
          }
          break;
        }
        hdlrOffset += hdlrBox.size;
        if (hdlrBox.size === 0) break;
      }
    }
    if (result.hasVideo && result.hasAudio) break;
    offset += trakBox.size;
    if (trakBox.size === 0) break;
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
    const brand = ascii(buffer, 8, 12).trim().toLowerCase();
    const isAudioBrand = brand.startsWith('m4a') || brand.startsWith('m4b');
    // For all brands, inspect moov boxes/tracks when present so a video track
    // is never overridden by an audio-oriented brand.
    const boxes = collectBoxes(buffer);
    const moov = boxes.find(b => b.type === 'moov');
    if (moov) {
      const moovEnd = moov.start + moov.size;
      const { hasVideo, hasAudio } = inspectTracks(buffer, moov.start, moovEnd);
      if (hasVideo) {
        return { kind: 'VIDEO', contentType: 'video/mp4', extension: 'mp4' };
      }
      // An M4A/M4B brand cannot establish audio by itself when a moov box exists.
      // Require a valid 'soun' handler for audio-only classification.
      if (hasAudio) {
        return { kind: 'AUDIO', contentType: 'audio/mp4', extension: 'm4a' };
      }
      // Ambiguous or unknown -> reject safely
      return null;
    }
    // No moov box: rely on brand only for known audio brands.
    if (isAudioBrand) {
      return { kind: 'AUDIO', contentType: 'audio/mp4', extension: 'm4a' };
    }
    // Generic brand but no moov box found -> reject ambiguous rather than assume video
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