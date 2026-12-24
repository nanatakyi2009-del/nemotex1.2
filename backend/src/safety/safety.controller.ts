import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  HttpStatus,
  Param,
  ParseUUIDPipe,
  Post,
  UseGuards,
} from '@nestjs/common';
import { Throttle } from '@nestjs/throttler';
import { CurrentUser, CurrentUser as CurrentUserType } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import {
  CreateAppealDto,
  CreateReportDto,
  EmergencyContactDto,
  TriggerSosDto,
} from './safety.dto';
import {
  AppealView,
  EmergencyContactView,
  ReportView,
  SafetyService,
  SosResultView,
} from './safety.service';

@Controller()
@UseGuards(JwtAuthGuard)
export class SafetyController {
  constructor(private readonly safety: SafetyService) {}

  @Post('reports')
  @Throttle({ default: { limit: 20, ttl: 60_000 } })
  createReport(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: CreateReportDto,
  ): Promise<ReportView> {
    return this.safety.createReport(user.userId, dto);
  }

  @Get('reports/me')
  myReports(@CurrentUser() user: CurrentUserType): Promise<ReportView[]> {
    return this.safety.myReports(user.userId);
  }

  @Post('appeals')
  @Throttle({ default: { limit: 10, ttl: 60_000 } })
  createAppeal(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: CreateAppealDto,
  ): Promise<AppealView> {
    return this.safety.createAppeal(user.userId, dto);
  }

  @Get('appeals/me')
  myAppeals(@CurrentUser() user: CurrentUserType): Promise<AppealView[]> {
    return this.safety.myAppeals(user.userId);
  }

  @Get('sos/contacts')
  listEmergencyContacts(
    @CurrentUser() user: CurrentUserType,
  ): Promise<EmergencyContactView[]> {
    return this.safety.listEmergencyContacts(user.userId);
  }

  @Post('sos/contacts')
  @Throttle({ default: { limit: 20, ttl: 60_000 } })
  addEmergencyContact(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: EmergencyContactDto,
  ): Promise<EmergencyContactView> {
    return this.safety.addEmergencyContact(user.userId, dto);
  }

  @Delete('sos/contacts/:id')
  @HttpCode(HttpStatus.NO_CONTENT)
  removeEmergencyContact(
    @CurrentUser() user: CurrentUserType,
    @Param('id', ParseUUIDPipe) id: string,
  ): Promise<void> {
    return this.safety.removeEmergencyContact(user.userId, id);
  }

  @Post('sos/trigger')
  @HttpCode(HttpStatus.OK)
  @Throttle({ default: { limit: 10, ttl: 60_000 } })
  triggerSos(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: TriggerSosDto,
  ): Promise<SosResultView> {
    return this.safety.triggerSos(user.userId, dto);
  }
}
