import { ServiceUnavailableException } from '@nestjs/common';
import {
  assertAssistantEnabled,
  createAssistantConfigFromEnv,
  DEFAULT_ASSISTANT_BASE_URL,
} from '../src/assistant/assistant.config';
import { BytePlusProvider } from '../src/assistant/assistant.provider';
import { parseSuggestions } from '../src/assistant/assistant.service';

describe('Assistant config and BytePlus provider', () => {
  afterEach(() => {
    jest.restoreAllMocks();
  });

  it('turns the assistant off unless ARK_API_KEY and ARK_MODEL are set', () => {
    const off = createAssistantConfigFromEnv({});
    expect(off).toMatchObject({ enabled: false, baseUrl: DEFAULT_ASSISTANT_BASE_URL });
    expect(() => assertAssistantEnabled(off)).toThrow(ServiceUnavailableException);

    expect(createAssistantConfigFromEnv({ ARK_API_KEY: 'key' }).enabled).toBe(false);
    expect(createAssistantConfigFromEnv({ ARK_MODEL: 'model' }).enabled).toBe(false);
    expect(
      createAssistantConfigFromEnv({ ARK_API_KEY: 'key', ARK_MODEL: 'model' }).enabled,
    ).toBe(true);
  });

  it('keeps a custom base URL without a trailing slash', () => {
    const config = createAssistantConfigFromEnv({
      ARK_API_KEY: 'key',
      ARK_MODEL: 'model',
      ARK_BASE_URL: 'https://ark.example.test/api/v3//',
    });
    expect(config.baseUrl).toBe('https://ark.example.test/api/v3');
  });

  it('posts chat completions to ModelArk with the API key and model', async () => {
    const fetchMock = jest.spyOn(global, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify({
          choices: [{ message: { role: 'assistant', content: '  Hello there!  ' } }],
        }),
        { status: 200 },
      ),
    );
    const provider = new BytePlusProvider({
      enabled: true,
      apiKey: 'ark-key',
      model: 'test-model',
      baseUrl: 'https://ark.example.test/api/v3',
    });

    const reply = await provider.complete([{ role: 'user', content: 'Hi' }]);

    expect(reply).toBe('Hello there!');
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('https://ark.example.test/api/v3/chat/completions');
    expect(init.method).toBe('POST');
    expect(init.headers).toMatchObject({
      Authorization: 'Bearer ark-key',
      'Content-Type': 'application/json',
    });
    expect(JSON.parse(init.body as string)).toEqual({
      model: 'test-model',
      messages: [{ role: 'user', content: 'Hi' }],
    });
  });

  it('throws on a rejected request or an empty response', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValue(new Response('bad key', { status: 401 }));
    const provider = new BytePlusProvider({
      enabled: true,
      apiKey: 'wrong',
      model: 'test-model',
      baseUrl: 'https://ark.example.test/api/v3',
    });
    await expect(provider.complete([{ role: 'user', content: 'Hi' }])).rejects.toThrow(
      'AI request failed (401)',
    );

    jest
      .spyOn(global, 'fetch')
      .mockResolvedValue(new Response(JSON.stringify({ choices: [] }), { status: 200 }));
    await expect(provider.complete([{ role: 'user', content: 'Hi' }])).rejects.toThrow(
      'no message content',
    );
  });

  it('parses suggestion lists from JSON, code fences and plain lines', () => {
    expect(parseSuggestions('["Sure", "On my way", "Thanks!"]')).toEqual([
      'Sure',
      'On my way',
      'Thanks!',
    ]);
    expect(parseSuggestions('```json\n["Yes", "No", "Maybe", "Extra"]\n```')).toEqual([
      'Yes',
      'No',
      'Maybe',
    ]);
    expect(parseSuggestions('1. Sounds good\n2. See you soon\n\n')).toEqual([
      'Sounds good',
      'See you soon',
    ]);
    expect(parseSuggestions('[]')).toEqual([]);
  });
});
