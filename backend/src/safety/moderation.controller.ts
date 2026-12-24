import {
  Body,
  Controller,
  ForbiddenException,
  Get,
  HttpCode,
  HttpStatus,
  Param,
  ParseUUIDPipe,
  Post,
  Query,
  UseGuards,
} from '@nestjs/common';
import { CurrentUser, CurrentUser as CurrentUserType } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import { PrismaService } from '../prisma/prisma.service';
import { isModeratorEmail } from './safety.config';
import {
  ListAppealsQueryDto,
  ListModerationQueryDto,
  ResolveAppealDto,
  ResolveReportDto,
} from './safety.dto';
import { AppealView, ReportView, SafetyService } from './safety.service';

/**
 * Moderation routes. They open only for accounts whose email is listed in
 * MODERATION_EMAILS. With no list, every call answers 403.
 */
@Controller('moderation')
@UseGuards(JwtAuthGuard)
export class ModerationController {
  constructor(
    private readonly safety: SafetyService,
    private readonly prisma: PrismaService,
  ) {}

  private async requireModerator(userId: string): Promise<void> {
    const user = await this.prisma.user.findUnique({
      where: { id: userId },
      select: { email: true },
    });
    if (!user || !isModeratorEmail(user.email)) {
      throw new ForbiddenException('Moderation is not enabled for this account');
    }
  }

  @Get('reports')
  async listReports(
    @CurrentUser() user: CurrentUserType,
    @Query() query: ListModerationQueryDto,
  ): Promise<ReportView[]> {
    await this.requireModerator(user.userId);
    return this.safety.listReportsForModeration(query.status);
  }

  @Post('reports/:id/resolve')
  @HttpCode(HttpStatus.OK)
  async resolveReport(
    @CurrentUser() user: CurrentUserType,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: ResolveReportDto,
  ): Promise<ReportView> {
    await this.requireModerator(user.userId);
    return this.safety.resolveReport(id, dto);
  }

  @Get('appeals')
  async listAppeals(
    @CurrentUser() user: CurrentUserType,
    @Query() query: ListAppealsQueryDto,
  ): Promise<AppealView[]> {
    await this.requireModerator(user.userId);
    return this.safety.listAppealsForModeration(query.status);
  }

  @Post('appeals/:id/resolve')
  @HttpCode(HttpStatus.OK)
  async resolveAppeal(
    @CurrentUser() user: CurrentUserType,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: ResolveAppealDto,
  ): Promise<AppealView> {
    await this.requireModerator(user.userId);
    return this.safety.resolveAppeal(id, dto);
  }
}
