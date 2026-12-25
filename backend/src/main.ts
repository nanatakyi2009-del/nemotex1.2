import 'reflect-metadata';
import { ValidationPipe, Logger } from '@nestjs/common';
import { NestFactory } from '@nestjs/core';
import type { NestExpressApplication } from '@nestjs/platform-express';
import { AppModule } from './app.module';
import { configureWebClient } from './web-client';

async function bootstrap(): Promise<void> {
  const app = await NestFactory.create<NestExpressApplication>(AppModule);
  // Render and other hosts put the API behind one TLS proxy. Trust that one
  // hop so rate limits and logs use the real client IP, not the proxy IP.
  app.set('trust proxy', 1);
  app.setGlobalPrefix('v1');
  app.useGlobalPipes(
    new ValidationPipe({
      whitelist: true,
      forbidNonWhitelisted: true,
      transform: true,
    }),
  );
  // Serve the web client at "/" when the web/ folder is present.
  configureWebClient(app);
  app.enableShutdownHooks();
  const port = Number(process.env.PORT ?? 3000);
  await app.listen(port);
  new Logger('Bootstrap').log(`NEMOTEX API listening on port ${port}`);
}

void bootstrap();
