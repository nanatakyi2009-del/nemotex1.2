import {
  BadRequestException,
  Controller,
  Delete,
  Get,
  HttpCode,
  HttpStatus,
  Param,
  ParseUUIDPipe,
  PayloadTooLargeException,
  Post,
  Query,
  Req,
  Res,
  UseGuards,
} from '@nestjs/common';
import { Request, Response } from 'express';
import { CurrentUser, CurrentUser as CurrentUserType } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import { MAX_MEDIA_BYTES } from './content-sniffer';
import { UploadMediaQueryDto } from './dto';
import { AttachmentView, MediaService } from './media.service';

/** Reads the raw request body and rejects it as soon as it is too large. */
function readRawBody(req: Request, maxBytes: number): Promise<Buffer> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    let total = 0;
    let done = false;
    req.on('data', (chunk: Buffer) => {
      if (done) return;
      total += chunk.length;
      if (total > maxBytes) {
        done = true;
        // Stop reading and discard the rest so the 413 response can be sent.
        req.resume();
        reject(new PayloadTooLargeException('File is too large'));
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (done) return;
      done = true;
      resolve(Buffer.concat(chunks));
    });
    req.on('error', () => {
      if (done) return;
      done = true;
      reject(new BadRequestException('Upload failed'));
    });
    req.on('aborted', () => {
      if (done) return;
      done = true;
      reject(new BadRequestException('Upload aborted'));
    });
  });
}

@Controller('media')
@UseGuards(JwtAuthGuard)
export class MediaController {
  constructor(private readonly media: MediaService) {}

  /** Uploads one file as the raw request body. The type is detected from bytes. */
  @Post()
  async upload(
    @CurrentUser() user: CurrentUserType,
    @Req() req: Request,
    @Query() query: UploadMediaQueryDto,
  ): Promise<AttachmentView> {
    const data = await readRawBody(req, MAX_MEDIA_BYTES);
    return this.media.upload(user.userId, data, {
      fileName: query.fileName,
      durationMs: query.durationMs,
    });
  }

  @Get(':id')
  async download(
    @CurrentUser() user: CurrentUserType,
    @Param('id', ParseUUIDPipe) id: string,
    @Res() res: Response,
  ): Promise<void> {
    const { attachment, data } = await this.media.download(user.userId, id);
    const inline = attachment.kind === 'IMAGE' || attachment.kind === 'VIDEO' || attachment.kind === 'AUDIO';
    const safeName = attachment.fileName.replace(/["\\\r\n]/g, '_');
    res.setHeader('Content-Type', attachment.contentType);
    res.setHeader('Content-Length', String(data.length));
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Cache-Control', 'private, no-store');
    res.setHeader(
      'Content-Disposition',
      `${inline ? 'inline' : 'attachment'}; filename="${safeName}"`,
    );
    res.status(200).send(data);
  }

  /** Cancels an upload that has not been attached to a message yet. */
  @Delete(':id')
  @HttpCode(HttpStatus.NO_CONTENT)
  remove(
    @CurrentUser() user: CurrentUserType,
    @Param('id', ParseUUIDPipe) id: string,
  ): Promise<void> {
    return this.media.removeUnattached(user.userId, id);
  }
}
