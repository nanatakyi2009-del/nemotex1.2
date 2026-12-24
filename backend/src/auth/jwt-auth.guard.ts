import {
  CanActivate,
  ExecutionContext,
  Injectable,
  UnauthorizedException,
} from '@nestjs/common';
import { Request } from 'express';
import { AuthService } from './auth.service';
import { AccessTokenPayload } from './auth.config';

export interface AuthenticatedRequest extends Request {
  user: AccessTokenPayload & { userId: string; sessionId: string; deviceId: string };
}

@Injectable()
export class JwtAuthGuard implements CanActivate {
  constructor(private readonly auth: AuthService) {}

  async canActivate(context: ExecutionContext): Promise<boolean> {
    const request = context.switchToHttp().getRequest<AuthenticatedRequest>();
    const header = request.headers.authorization;
    if (!header || !header.startsWith('Bearer ')) {
      throw new UnauthorizedException('Missing access token');
    }
    const token = header.slice('Bearer '.length).trim();
    const payload = await this.auth.verifyAccessToken(token);
    request.user = {
      ...payload,
      userId: payload.sub,
      sessionId: payload.sid,
      deviceId: payload.did,
    };
    return true;
  }
}
