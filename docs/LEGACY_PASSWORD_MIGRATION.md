# Legacy subscriber password — safe Firestore migration (owner-run only)

## Finding (Phase 7A/7B audit)
Pre-7A app wrote `subscribers/{id}.password` in plaintext to Firestore (`toCreateMap` + repository update). Phase 7A removed all writes and rules now reject the field on write (`!('password' in data)`). **Existing documents may still contain the field.** No production data was modified by Phase 7A/7B.

## Owner-run migration (do NOT run from app; run once with admin credentials)
1. Export backup of `users/{uid}/subscribers` (Firestore export or console) and store offline.
2. For each subscriber document containing `password`, using an Admin SDK / console batch:
   `update { password: FieldValue.delete() }` — never log the old value.
3. Verify: query `subscribers where password exists` returns 0; spot-check a migrated subscriber in app (login fields are local-only legacy; users re-enter if needed).
4. Rotate subscriber PPPoE/CPE passwords on the NAS/devices for any account whose password was ever in Firestore (assume exposed to anyone with past read access to that user-scoped collection).
5. Deploy updated `firestore.rules` **before** migration completes? Rules already reject writes with `password`; deletes via Admin SDK bypass rules. Client deletes of the field also work (update without the key does not remove it — use explicit delete).

## App-side state after removal
- `Subscriber.password` is deprecated local-only; UI shows masked field labeled local-only.
- Guest/Room seeds contain no subscriber passwords.
- Backups already exclude `password` keys (NocBackupRestoreEngine).
- Android Auto Backup disabled (`allowBackup=false`) + DB exclusions.

## Credential storage rule going forward
Router/device secrets: `KeystoreCredentialVault` (AndroidKeyStore AES-GCM) only. Subscriber secrets: do not persist; if a future feature needs CPE login, store Keystore-encrypted, never in Firestore/Room plaintext/export.
