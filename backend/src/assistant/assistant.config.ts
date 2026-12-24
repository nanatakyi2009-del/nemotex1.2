import { ServiceUnavailableException } from '@nestjs/common';

export interface AssistantConfig {
  enabled: boolean;
  apiKey: string;
  model: string;
  baseUrl: string;
}

export const ASSISTANT_CONFIG = Symbol('ASSISTANT_CONFIG');

/** BytePlus ModelArk data plane base URL (OpenAI-compatible chat completions). */
export const DEFAULT_ASSISTANT_BASE_URL = 'https://ark.ap-southeast.bytepluses.com/api/v3';

/**
 * Reads BytePlus ModelArk settings from the environment. The assistant is on
 * only when both `ARK_API_KEY` and `ARK_MODEL` are set. `ARK_BASE_URL` can
 * override the default data plane URL.
 */
export function createAssistantConfigFromEnv(
  env: NodeJS.ProcessEnv = process.env,
): AssistantConfig {
  const apiKey = env.ARK_API_KEY?.trim() ?? '';
  const model = env.ARK_MODEL?.trim() ?? '';
  const baseUrl = (env.ARK_BASE_URL?.trim() || DEFAULT_ASSISTANT_BASE_URL).replace(/\/+$/, '');
  return { enabled: apiKey.length > 0 && model.length > 0, apiKey, model, baseUrl };
}

export function assertAssistantEnabled(config: AssistantConfig): void {
  if (!config.enabled) {
    throw new ServiceUnavailableException('AI assistant is not enabled on this server');
  }
}
