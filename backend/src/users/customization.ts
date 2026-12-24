import { Prisma } from '@prisma/client';

// Allowed options for the Phase 8 avatar and pet studio. The Android client
// uses the same ids to draw the pixel art.
export const AVATAR_BACKGROUNDS = ['navy', 'coral', 'turquoise', 'mist', 'plum'] as const;
export const AVATAR_BODIES = ['coral', 'turquoise', 'mist', 'gold', 'lilac'] as const;
export const AVATAR_EYES = ['dot', 'wide', 'sleepy', 'happy', 'star'] as const;
export const AVATAR_ACCESSORIES = ['none', 'hat', 'glasses', 'headphones', 'crown'] as const;

export const PET_SPECIES = ['cat', 'dog', 'bunny', 'bot', 'dragon'] as const;
export const PET_COLORS = ['navy', 'coral', 'turquoise', 'mist', 'gold'] as const;
export const PET_ACCESSORIES = ['none', 'bow', 'scarf', 'sparkle'] as const;

export interface AvatarConfig {
  background: string;
  body: string;
  eyes: string;
  accessory: string;
}

export interface PetConfig {
  species: string;
  color: string;
  accessory: string;
  name: string;
}

/** Public profile fields shared by user, profile and peer views. */
export interface ProfileFields {
  displayName: string;
  bio: string | null;
  avatarUrl: string | null;
  avatarConfig: AvatarConfig | null;
  pet: PetConfig | null;
}

type StoredProfile = {
  displayName: string;
  bio: string | null;
  avatarUrl: string | null;
  avatarConfig: Prisma.JsonValue | null;
  pet: Prisma.JsonValue | null;
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** Reads the stored avatar options. Missing or unknown shapes become null. */
export function toAvatarConfig(value: Prisma.JsonValue | null | undefined): AvatarConfig | null {
  if (!isRecord(value)) return null;
  const { background, body, eyes, accessory } = value;
  if (
    typeof background !== 'string' ||
    typeof body !== 'string' ||
    typeof eyes !== 'string' ||
    typeof accessory !== 'string'
  ) {
    return null;
  }
  return { background, body, eyes, accessory };
}

/** Reads the stored pet. Missing or unknown shapes become null. */
export function toPetConfig(value: Prisma.JsonValue | null | undefined): PetConfig | null {
  if (!isRecord(value)) return null;
  const { species, color, accessory, name } = value;
  if (
    typeof species !== 'string' ||
    typeof color !== 'string' ||
    typeof accessory !== 'string' ||
    typeof name !== 'string'
  ) {
    return null;
  }
  return { species, color, accessory, name };
}

/** Builds the profile block sent to clients from a stored profile row. */
export function toProfileFields(
  profile: StoredProfile | null | undefined,
  fallbackName: string,
): ProfileFields {
  return {
    displayName: profile?.displayName ?? fallbackName,
    bio: profile?.bio ?? null,
    avatarUrl: profile?.avatarUrl ?? null,
    avatarConfig: toAvatarConfig(profile?.avatarConfig),
    pet: toPetConfig(profile?.pet),
  };
}
