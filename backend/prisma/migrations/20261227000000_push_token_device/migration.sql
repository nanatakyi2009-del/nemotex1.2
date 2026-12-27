-- Link push tokens to a device. Existing rows have no device identity, so
-- remove them; each device registers its token again after this deploy.
DELETE FROM "PushToken";

-- AlterTable
ALTER TABLE "PushToken" ADD COLUMN "deviceId" UUID NOT NULL;

-- CreateIndex
CREATE INDEX "PushToken_deviceId_idx" ON "PushToken"("deviceId");

-- AddForeignKey
ALTER TABLE "PushToken" ADD CONSTRAINT "PushToken_deviceId_fkey" FOREIGN KEY ("deviceId") REFERENCES "Device"("id") ON DELETE CASCADE ON UPDATE CASCADE;
