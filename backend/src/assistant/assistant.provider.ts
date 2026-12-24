import { AssistantConfig } from './assistant.config';

export type AssistantRole = 'system' | 'user' | 'assistant';

export interface ProviderMessage {
  role: AssistantRole;
  content: string;
}

/** Text generation provider. Tests replace it with a recording fake. */
export interface AiProvider {
  complete(messages: ProviderMessage[]): Promise<string>;
}

export const AI_PROVIDER = Symbol('AI_PROVIDER');

interface ChatCompletionResponse {
  choices?: { message?: { content?: unknown } }[];
}

/**
 * Calls BytePlus ModelArk chat completions (OpenAI-compatible API) with the
 * configured API key and model ID. See
 * https://ai.byteplus.com/ark/region:ap-southeast-1/docs/chat-api
 */
export class BytePlusProvider implements AiProvider {
  constructor(private readonly config: AssistantConfig) {}

  async complete(messages: ProviderMessage[]): Promise<string> {
    const response = await fetch(`${this.config.baseUrl}/chat/completions`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${this.config.apiKey}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ model: this.config.model, messages }),
    });
    if (!response.ok) {
      const body = await response.text().catch(() => '');
      throw new Error(`AI request failed (${response.status}) ${body.slice(0, 200)}`);
    }
    const data = (await response.json().catch(() => null)) as ChatCompletionResponse | null;
    const content = data?.choices?.[0]?.message?.content;
    if (typeof content !== 'string') {
      throw new Error('AI response has no message content');
    }
    return content.trim();
  }
}
