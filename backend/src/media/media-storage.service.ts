import { Injectable } from '@nestjs/common';
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import path from 'node:path';

/**
 * Private file storage on the local disk. Files are written under
 * `MEDIA_DIR` with server-generated keys, and are only served through the
 * authorized media endpoint. The class is the single storage seam, so a
 * shared object store can replace it without changing the API.
 */
@Injectable()
export class MediaStorageService {
  private readonly dir: string;

  constructor() {
    this.dir = process.env.MEDIA_DIR ?? path.join(process.cwd(), 'data', 'media');
  }

  async save(storageKey: string, data: Buffer): Promise<void> {
    this.assertStorageKey(storageKey);
    await mkdir(this.dir, { recursive: true, mode: 0o700 });
    await writeFile(path.join(this.dir, storageKey), data, { mode: 0o600 });
  }

  async read(storageKey: string): Promise<Buffer | null> {
    try {
      this.assertStorageKey(storageKey);
      return await readFile(path.join(this.dir, storageKey));
    } catch {
      return null;
    }
  }

  async remove(storageKey: string): Promise<void> {
    this.assertStorageKey(storageKey);
    await rm(path.join(this.dir, storageKey), { force: true });
  }

  private assertStorageKey(storageKey: string): void {
    if (
      storageKey.length === 0 ||
      storageKey.includes('/') ||
      storageKey.includes('\\') ||
      storageKey !== path.basename(storageKey)
    ) {
      throw new Error('Invalid media storage key');
    }
  }
}
