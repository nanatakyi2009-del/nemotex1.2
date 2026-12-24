import {
  createSmsTransportFromEnv,
  LogSmsTransport,
  SentSmsTransport,
} from '../src/sms/sms.service';

describe('SMS transport selection and Sent API', () => {
  afterEach(() => {
    jest.restoreAllMocks();
  });

  it('uses the log transport when SENT_API_KEY is not set', () => {
    expect(createSmsTransportFromEnv({})).toBeInstanceOf(LogSmsTransport);
    expect(createSmsTransportFromEnv({ SENT_API_KEY: '' })).toBeInstanceOf(LogSmsTransport);
  });

  it('uses the Sent transport when SENT_API_KEY is set', () => {
    expect(createSmsTransportFromEnv({ SENT_API_KEY: 'sent-key' })).toBeInstanceOf(
      SentSmsTransport,
    );
  });

  it('posts the SMS to the Sent v3 messages endpoint', async () => {
    const fetchMock = jest
      .spyOn(global, 'fetch')
      .mockResolvedValue(new Response('{}', { status: 202 }));
    const transport = new SentSmsTransport('sent-key');

    await transport.send({ to: '+15551234567', text: 'Your code is ABC' });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('https://api.sent.dm/v3/messages');
    expect(init.method).toBe('POST');
    expect(init.headers).toMatchObject({
      'x-api-key': 'sent-key',
      'Content-Type': 'application/json',
    });
    expect(JSON.parse(init.body as string)).toEqual({
      to: ['+15551234567'],
      text: 'Your code is ABC',
      channel: ['sms'],
    });
  });

  it('throws when Sent rejects the message', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValue(new Response('bad key', { status: 401 }));
    const transport = new SentSmsTransport('wrong-key');
    await expect(transport.send({ to: '+15551234567', text: 'Hi' })).rejects.toThrow(
      'SMS delivery failed (401)',
    );
  });
});
