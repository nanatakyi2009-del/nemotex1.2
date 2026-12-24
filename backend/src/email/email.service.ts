import { Inject, Injectable, Logger } from '@nestjs/common';

export interface EmailMessage {
  to: string;
  subject: string;
  text: string;
}

/** Sends one plain-text email. Tests replace it with a recording fake. */
export interface EmailTransport {
  send(message: EmailMessage): Promise<void>;
}

export const EMAIL_TRANSPORT = Symbol('EMAIL_TRANSPORT');

/**
 * Development transport: writes the email to the server log. Used only when
 * no email provider is configured, so the flow can be tried locally.
 */
export class LogEmailTransport implements EmailTransport {
  private readonly logger = new Logger('Email');

  async send(message: EmailMessage): Promise<void> {
    this.logger.log(`To: ${message.to} | ${message.subject} | ${message.text}`);
  }
}

/** Sends email through the Resend HTTP API (https://resend.com/docs/api-reference). */
export class ResendEmailTransport implements EmailTransport {
  private readonly logger = new Logger('Email');

  constructor(
    private readonly apiKey: string,
    private readonly from: string,
  ) {}

  async send(message: EmailMessage): Promise<void> {
    const response = await fetch('https://api.resend.com/emails', {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${this.apiKey}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        from: this.from,
        to: [message.to],
        subject: message.subject,
        text: message.text,
      }),
    });
    if (!response.ok) {
      const body = await response.text().catch(() => '');
      this.logger.warn(`Resend rejected an email: ${response.status} ${body}`);
      throw new Error(`Email delivery failed (${response.status})`);
    }
  }
}

@Injectable()
export class EmailService {
  private readonly logger = new Logger(EmailService.name);

  constructor(@Inject(EMAIL_TRANSPORT) private readonly transport: EmailTransport) {}

  private appUrl(): string {
    return (process.env.APP_PUBLIC_URL ?? 'https://nemotex.app').replace(/\/+$/, '');
  }

  async sendVerificationCode(to: string, code: string): Promise<void> {
    await this.transport.send({
      to,
      subject: 'NEMOTEX email verification code',
      text: [
        `Your NEMOTEX verification code is ${code}.`,
        'Enter it in the app under Settings > Verify email.',
        `The code expires in 24 hours. Open ${this.appUrl()}`,
        'If you did not create this account, ignore this email.',
      ].join('\n'),
    });
  }

  async sendPasswordResetCode(to: string, code: string): Promise<void> {
    await this.transport.send({
      to,
      subject: 'NEMOTEX password reset code',
      text: [
        `Your NEMOTEX password reset code is ${code}.`,
        'Enter it in the app to set a new password.',
        `The code expires in 1 hour. Open ${this.appUrl()}`,
        'If you did not ask for a reset, ignore this email. Your password did not change.',
      ].join('\n'),
    });
  }

  /** Sends an email without failing the calling request. Returns true on success. */
  async trySend(kind: 'verify' | 'reset', to: string, code: string): Promise<boolean> {
    try {
      if (kind === 'verify') await this.sendVerificationCode(to, code);
      else await this.sendPasswordResetCode(to, code);
      return true;
    } catch (error) {
      this.logger.warn(
        `Could not send ${kind} email to ${to}: ${error instanceof Error ? error.message : String(error)}`,
      );
      return false;
    }
  }
}
