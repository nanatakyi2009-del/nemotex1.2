import {
  Body,
  Controller,
  Get,
  HttpCode,
  HttpStatus,
  Param,
  ParseUUIDPipe,
  Post,
  UseGuards,
} from '@nestjs/common';
import { CurrentUser } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import { CallConfigView } from './calls.config';
import {
  AnswerCallDto,
  IceCandidateDto,
  IceRestartAnswerDto,
  IceRestartOfferDto,
  StartCallDto,
} from './calls.dto';
import { CallsService, CallView } from './calls.service';

@Controller('calls')
@UseGuards(JwtAuthGuard)
export class CallsController {
  constructor(private readonly calls: CallsService) {}

  /**
   * Tell the client whether calls are on and which ICE servers to use. TURN
   * credentials are time-limited and bound to the authenticated user.
   */
  @Get('config')
  config(@CurrentUser() user: { userId: string }): CallConfigView {
    return this.calls.getConfigForUser(user.userId);
  }

  /** Starts a call in a direct conversation. Sends `call.incoming` to the peer. */
  @Post()
  start(
    @CurrentUser() user: { userId: string },
    @Body() dto: StartCallDto,
  ): Promise<CallView> {
    return this.calls.startCall(user.userId, dto);
  }

  @Get(':id')
  get(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
  ): CallView {
    return this.calls.get(user.userId, id);
  }

  /** Callee accepts the call with an SDP answer. Sends `call.answered`. */
  @Post(':id/answer')
  @HttpCode(HttpStatus.OK)
  answer(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: AnswerCallDto,
  ): CallView {
    return this.calls.answer(user.userId, id, dto);
  }

  /** Relays one ICE candidate to the other side as `call.ice`. */
  @Post(':id/ice')
  @HttpCode(HttpStatus.NO_CONTENT)
  relayIce(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: IceCandidateDto,
  ): void {
    this.calls.relayIce(user.userId, id, dto);
  }

  /** Begins server-authoritative ICE restart ownership. */
  @Post(':id/ice-restart/begin')
  @HttpCode(HttpStatus.OK)
  beginIceRestart(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
  ): { restartId: string; generation: number } {
    return this.calls.beginIceRestart(user.userId, id);
  }

  /** Submits and relays an ICE restart offer. */
  @Post(':id/ice-restart')
  @HttpCode(HttpStatus.OK)
  iceRestart(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: IceRestartOfferDto,
  ): { restartId: string; generation: number } {
    return this.calls.submitIceRestartOffer(user.userId, id, dto);
  }

  /** Submits and relays an ICE restart answer. */
  @Post(':id/ice-restart/answer')
  @HttpCode(HttpStatus.OK)
  iceRestartAnswer(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: IceRestartAnswerDto,
  ): { restartId: string; generation: number } {
    return this.calls.submitIceRestartAnswer(user.userId, id, dto);
  }

  /** Callee rejects a ringing call. Sends `call.declined` to the caller. */
  @Post(':id/decline')
  @HttpCode(HttpStatus.NO_CONTENT)
  decline(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
  ): void {
    this.calls.decline(user.userId, id);
  }

  /** Either side ends the call. Sends `call.ended` to the other side. */
  @Post(':id/end')
  @HttpCode(HttpStatus.NO_CONTENT)
  end(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
  ): void {
    this.calls.end(user.userId, id);
  }
}
