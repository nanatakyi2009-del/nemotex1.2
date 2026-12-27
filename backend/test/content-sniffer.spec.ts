import { sanitizeFileName, sniffContent } from '../src/media/content-sniffer';

function box(type: string, content: Buffer): Buffer {
  const size = 8 + content.length;
  const header = Buffer.alloc(8);
  header.writeUInt32BE(size, 0);
  header.write(type, 4, 4, 'ascii');
  return Buffer.concat([header, content]);
}

function extBox(type: string, content: Buffer): Buffer {
  const size = 16 + content.length;
  const header = Buffer.alloc(16);
  header.writeUInt32BE(1, 0);
  header.write(type, 4, 4, 'ascii');
  header.writeBigUInt64BE(BigInt(size), 8);
  return Buffer.concat([header, content]);
}

function ftyp(brand: string): Buffer {
  const content = Buffer.alloc(8);
  Buffer.from(brand.padEnd(4, ' ').slice(0, 4), 'ascii').copy(content, 0);
  content.writeUInt32BE(0, 4);
  const compat = Buffer.from(brand.padEnd(4, ' ').slice(0, 4), 'ascii');
  return box('ftyp', Buffer.concat([content, compat]));
}

function hdlrContent(handler: string): Buffer {
  const content = Buffer.alloc(4 + 4 + 4 + 1);
  content.writeUInt32BE(0, 0);
  content.writeUInt32BE(0, 4);
  Buffer.from(handler, 'ascii').copy(content, 8);
  content[12] = 0;
  return content;
}

function hdlr(handler: string): Buffer {
  return box('hdlr', hdlrContent(handler));
}

function mdia(handler: string): Buffer {
  return box('mdia', hdlr(handler));
}

function trak(handler: string): Buffer {
  return box('trak', mdia(handler));
}

function moov(handlers: string[]): Buffer {
  return box('moov', Buffer.concat(handlers.map(trak)));
}

function extHdlr(handler: string): Buffer {
  return extBox('hdlr', hdlrContent(handler));
}

function extMdia(handler: string): Buffer {
  return extBox('mdia', extHdlr(handler));
}

function extTrak(handler: string): Buffer {
  return extBox('trak', extMdia(handler));
}

function extMoov(handlers: string[]): Buffer {
  return extBox('moov', Buffer.concat(handlers.map(extTrak)));
}

describe('content sniffer', () => {
  it('rejects M4A brand without moov', () => {
    const buf = ftyp('M4A ');
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects M4B brand without moov', () => {
    const buf = ftyp('M4B ');
    expect(sniffContent(buf)).toBeNull();
  });

  it('does not classify isom brand alone as audio', () => {
    const buf = ftyp('isom');
    const res = sniffContent(buf);
    expect(res?.kind).not.toBe('AUDIO');
  });

  it('does not classify mp42 brand alone as audio', () => {
    const buf = ftyp('mp42');
    const res = sniffContent(buf);
    expect(res?.kind).not.toBe('AUDIO');
  });

  it('does not classify mp41 brand alone as audio', () => {
    const buf = ftyp('mp41');
    const res = sniffContent(buf);
    expect(res?.kind).not.toBe('AUDIO');
  });

  it('rejects mixed-case M4A brand without moov', () => {
    const buf = ftyp('M4a ');
    expect(sniffContent(buf)).toBeNull();
    const mixed = ftyp('M4a ');
    expect(sniffContent(mixed)).toBeNull();
  });

  it('classifies audio-only file with sound track as audio', () => {
    const buf = Buffer.concat([ftyp('isom'), moov(['soun'])]);
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'AUDIO', contentType: 'audio/mp4', extension: 'm4a' });
  });

  it('classifies video file with video track as video', () => {
    const buf = Buffer.concat([ftyp('isom'), moov(['vide'])]);
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'VIDEO', contentType: 'video/mp4', extension: 'mp4' });
  });

  it('classifies mixed tracks as video', () => {
    const buf = Buffer.concat([ftyp('isom'), moov(['soun', 'vide'])]);
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'VIDEO' });
  });

  it('does not let M4A brand override a video track', () => {
    const buf = Buffer.concat([ftyp('M4A '), moov(['vide'])]);
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'VIDEO' });
  });

  it('rejects M4A brand with an empty moov box', () => {
    const buf = Buffer.concat([ftyp('M4A '), box('moov', Buffer.alloc(0))]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects a malformed hdlr box', () => {
    const hdlrBox = box('hdlr', Buffer.from([0]));
    const mdiaBox = box('mdia', hdlrBox);
    const trakBox = box('trak', mdiaBox);
    const moovBox = box('moov', trakBox);
    const buf = Buffer.concat([ftyp('M4A '), moovBox]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects a missing handler', () => {
    const buf = Buffer.concat([ftyp('M4A '), box('moov', box('trak', box('mdia', Buffer.alloc(0))))]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects truncated nested boxes', () => {
    const buf = Buffer.concat([
      ftyp('M4A '),
      box('moov', Buffer.concat([Buffer.from([0, 0, 0, 100, 0x74, 0x72, 0x61, 0x6b])])),
    ]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects malformed file', () => {
    const buf = Buffer.from([0x00, 0x00, 0x00]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects empty buffer', () => {
    expect(sniffContent(Buffer.alloc(0))).toBeNull();
  });

  it('rejects truncated ftyp', () => {
    const buf = Buffer.from('ftyp');
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects undersized ftyp payload', () => {
    const buf = Buffer.concat([box('ftyp', Buffer.from('M4A ')), box('moov', box('trak', box('mdia', hdlr('soun'))))]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects duplicate moov boxes', () => {
    const buf = Buffer.concat([ftyp('isom'), moov(['soun']), moov(['soun'])]);
    expect(sniffContent(buf)).toBeNull();
  });

  // New tests for final parser corrections
  it('classifies audio-only file with extended-size boxes', () => {
    const buf = Buffer.concat([ftyp('isom'), extMoov(['soun'])]);
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'AUDIO', contentType: 'audio/mp4', extension: 'm4a' });
  });

  it('rejects truncated extended header', () => {
    const buf = Buffer.concat([ftyp('isom'), Buffer.from([0, 0, 0, 1, 0x6d, 0x6f, 0x6f, 0x76, 0, 0, 0, 0])]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects invalid box size', () => {
    const buf = Buffer.concat([ftyp('isom'), Buffer.from([0, 0, 0, 4, 0x6d, 0x6f, 0x6f, 0x76])]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects malformed trailing bytes', () => {
    const buf = Buffer.concat([ftyp('isom'), moov(['soun']), Buffer.from([0x00])]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects valid audio track combined with malformed track', () => {
    const buf = Buffer.concat([ftyp('isom'), box('moov', Buffer.concat([trak('soun'), box('trak', Buffer.alloc(0))]))]);
    expect(sniffContent(buf)).toBeNull();
  });

  it('rejects M4A brand with extended moov containing no sound track', () => {
    const buf = Buffer.concat([ftyp('M4A '), extMoov(['vide'])]);
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'VIDEO' });
  });
});

describe('sanitizeFileName', () => {
  it('removes control characters', () => {
    expect(sanitizeFileName('a\u0000b\u001fc.txt', 'fallback')).toBe('abc.txt');
  });

  it('strips leading dots', () => {
    expect(sanitizeFileName('...secret.txt', 'fallback')).toBe('secret.txt');
  });

  it('handles Windows paths', () => {
    expect(sanitizeFileName('C:\\folder\\file.txt', 'fallback')).toBe('file.txt');
  });

  it('handles Unix paths', () => {
    expect(sanitizeFileName('/tmp/file.txt', 'fallback')).toBe('file.txt');
  });

  it('keeps ordinary filenames', () => {
    expect(sanitizeFileName('photo 1.jpg', 'fallback')).toBe('photo 1.jpg');
  });
});
