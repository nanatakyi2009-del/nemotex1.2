-- Phase 8: avatar and pet studio choices on the profile.
ALTER TABLE "Profile" ADD COLUMN "avatarConfig" JSONB;
ALTER TABLE "Profile" ADD COLUMN "pet" JSONB;
