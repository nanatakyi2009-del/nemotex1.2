import { createParamDecorator, ExecutionContext } from '@nestjs/common';
import { AuthenticatedRequest } from './jwt-auth.guard';

export interface CurrentUser {
  userId: string;
  sessionId: string;
  deviceId: string;
}

export const CurrentUser = createParamDecorator(
  (_data: unknown, context: ExecutionContext): CurrentUser => {
    const request = context.switchToHttp().getRequest<AuthenticatedRequest>();
    return {
      userId: request.user.userId,
      sessionId: request.user.sessionId,
      deviceId: request.user.deviceId,
    };
  },
);
