/**
 * Emails of the people who can use the moderation routes.
 * Set MODERATION_EMAILS to a comma-separated list. When it is empty, every
 * moderation route answers 403.
 */
export function moderationEmails(env: NodeJS.ProcessEnv = process.env): string[] {
  return (env.MODERATION_EMAILS ?? '')
    .split(',')
    .map((email) => email.trim().toLowerCase())
    .filter((email) => email.length > 0);
}

export function isModeratorEmail(
  email: string,
  env: NodeJS.ProcessEnv = process.env,
): boolean {
  return moderationEmails(env).includes(email.trim().toLowerCase());
}
