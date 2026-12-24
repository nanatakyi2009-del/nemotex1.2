import { INestApplication, ValidationPipe } from '@nestjs/common';
import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';
import request from 'supertest';
import { AppModule } from '../src/app.module';
import { configureWebClient } from '../src/web-client';
import { RunningTestDb, startTestDb } from './embedded-db';

describe('Phase 11: web client served by the backend', () => {
  let db: RunningTestDb;
  let app: NestExpressApplication & INestApplication;

  beforeAll(async () => {
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] }).compile();
    app = moduleRef.createNestApplication<NestExpressApplication>();
    app.setGlobalPrefix('v1');
    app.useGlobalPipes(
      new ValidationPipe({ whitelist: true, forbidNonWhitelisted: true, transform: true }),
    );
    expect(configureWebClient(app)).toBe(true);
    await app.listen(0, '127.0.0.1');
  });

  afterAll(async () => {
    await app?.close();
    await db?.stop();
  });

  it('serves the app shell and static files without hiding the API', async () => {
    const html = await request(app.getHttpServer()).get('/').expect(200);
    expect(html.headers['content-type']).toContain('text/html');
    expect(html.text).toContain('NEMOTEX');
    expect(html.text).toContain('/app.js');

    const script = await request(app.getHttpServer()).get('/app.js').expect(200);
    expect(script.text).toContain('conversationTitle');

    const css = await request(app.getHttpServer()).get('/styles.css').expect(200);
    expect(css.text).toContain('--navy');

    const manifest = await request(app.getHttpServer())
      .get('/manifest.webmanifest')
      .expect(200);
    expect(JSON.parse(manifest.text)).toMatchObject({
      name: 'NEMOTEX',
      display: 'standalone',
      start_url: '/',
    });

    await request(app.getHttpServer()).get('/sw.js').expect(200);
    await request(app.getHttpServer()).get('/icon.svg').expect(200);

    // The API keeps its /v1 prefix and security.
    const health = await request(app.getHttpServer()).get('/v1/health').expect(200);
    expect(health.body.status).toBe('ok');
    await request(app.getHttpServer()).get('/v1/conversations').expect(401);
  });
});
