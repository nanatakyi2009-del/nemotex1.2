import { sniffContent } from '../src/media/content-sniffer';

function box(type: string, content: Buffer): Buffer {
  const size = 8 + content.length;
  const header = Buffer.alloc(8);
  header.writeUInt32BE(size, 0);
  header.write(type, 4, 4, 'ascii');
  return Buffer.concat([header, content]);
}

function ftyp(brand: string): Buffer {
  const content = Buffer.alloc(8);
  Buffer.from(brand.padEnd(4, ' ').slice(0, 4), 'ascii').copy(content, 0);
  // minor version
  content.writeUInt32BE(0, 4);
  // one compatible brand
  const compat = Buffer.from(brand.padEnd(4, ' ').slice(0, 4), 'ascii');
  return box('ftyp', Buffer.concat([content, compat]));
}

function hdlr(handler: string): Buffer {
  const content = Buffer.alloc(4 + 4 + 4 + 1);
  // version(1)+flags(3) = 0
  content.writeUInt32BE(0, 0);
  // pre_defined
  content.writeUInt32BE(0, 4);
  Buffer.from(handler, 'ascii').copy(content, 8);
  content[12] = 0;
  return box('hdlr', content);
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

describe('content sniffer', () => {
  it('classifies M4A brand as audio', () => {
    const buf = ftyp('M4A ');
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'AUDIO', contentType: 'audio/mp4', extension: 'm4a' });
  });

  it('classifies M4B brand as audio', () => {
    const buf = ftyp('M4B ');
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'AUDIO', contentType: 'audio/mp4', extension: 'm4a' });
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

  it('handles mixed-case brands case-insensitively', () => {
    const buf = ftyp('m4a ');
    // uppercase brand
    const buf2 = Buffer.from(ftyp('m4a '));
    // replace brand bytes to mixed case 'M4a '
    const res = sniffContent(buf);
    expect(res).toMatchObject({ kind: 'AUDIO' });
    // mixed case variant
    const mixed = ftyp('M4a ');
    expect(sniffContent(mixed)).toMatchObject({ kind: 'AUDIO' });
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
});