import { Inject, Injectable, Logger } from '@nestjs/common';

export interface SmsMessage {
  to: string;
  text: string;
}

/** Sends one plain-text SMS. Tests replace it with a recording fake. */
export interface SmsTransport {
  send(message: SmsMessage): Promise<void>;
}

export const SMS_TRANSPORT = Symbol('SMS_TRANSPORT');

/**
 * Development transport: writes the SMS to the server log. Used only when
 * no SMS provider is configured, so the flow can be tried locally.
 */
export class LogSmsTransport implements SmsTransport {
  private readonly logger = new Logger('Sms');

  async send(message: SmsMessage): Promise<void> {
    this.logger.log(`To: ${message.to} | ${message.text}`);
  }
}

/**
 * Sends SMS through the Sent HTTP API v3
 * (https://docs.sent.dm/docs/reference/api/message). The Sent dashboard must
 * hold an SMS-enabled sender for the account that owns the API key.
 */
export class SentSmsTransport implements SmsTransport {
  private readonly logger = new Logger('Sms');

  constructor(private readonly apiKey: string) {}

  async send(message: SmsMessage): Promise<void> {
    const response = await fetch('https://api.sent.dm/v3/messages', {
      method: 'POST',
      headers: {
        'x-api-key': this.apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        to: [message.to],
        text: message.text,
        channel: ['sms'],
      }),
    });
    if (!response.ok) {
      const body = await response.text().catch(() => '');
      this.logger.warn(`Sent rejected an SMS: ${response.status} ${body}`);
      throw new Error(`SMS delivery failed (${response.status})`);
    }
  }
}

/** Picks the Sent transport when SENT_API_KEY is set, else the log transport. */
export function createSmsTransportFromEnv(
  env: NodeJS.ProcessEnv = process.env,
): SmsTransport {
  const apiKey = env.SENT_API_KEY;
  if (apiKey) return new SentSmsTransport(apiKey);
  return new LogSmsTransport();
}

@Injectable()
export class SmsService {
  private readonly logger = new Logger(SmsService.name);

  constructor(@Inject(SMS_TRANSPORT) private readonly transport: SmsTransport) {}

  async sendVerificationCode(to: string, code: string): Promise<void> {
    await this.transport.send({
      to,
      text: [
        `Your NEMOTEX verification code is ${code}.`,
        'It expires in 24 hours.',
        'If you did not create this account, ignore this message.',
      ].join(' '),
    });
  }

  /**
   * Sends one Emergency SOS alert SMS. Returns true on success and never
   * throws, so one bad number cannot stop the other alerts.
   */
  async trySendEmergencyAlert(
    to: string,
    senderName: string,
    message: string | null,
    latitude: number | null,
    longitude: number | null,
  ): Promise<boolean> {
    const parts = [`NEMOTEX SOS alert from ${senderName}.`];
    if (message) parts.push(message);
    if (latitude !== null && longitude !== null) {
      parts.push(`Location: https://maps.google.com/?q=${latitude},${longitude}`);
    } else {
      parts.push('Location is not available.');
    }
    try {
      await this.transport.send({ to, text: parts.join(' ') });
      return true;
    } catch (error) {
      this.logger.warn(
        `Could not send SOS SMS to ${to}: ${error instanceof Error ? error.message : String(error)}`,
      );
      return false;
    }
  }

  /** Sends an SMS without failing the calling request. Returns true on success. */
  async trySendVerificationCode(to: string, code: string): Promise<boolean> {
    try {
      await this.sendVerificationCode(to, code);
      return true;
    } catch (error) {
      this.logger.warn(
        `Could not send SMS to ${to}: ${error instanceof Error ? error.message : String(error)}`,
      );
      return false;
    }
  }
}
