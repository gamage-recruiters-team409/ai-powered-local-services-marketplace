# Migration: `users.googleId` Partial Unique Index

**Collection:** `users`  
**Field:** `googleId`  
**Index Name:** `googleId_1`

## Specification

- **Key:** `{ googleId: 1 }`
- **Unique:** `true`
- **Partial Filter:** `{ googleId: { $type: "string" } }`

This ensures every linked Google `sub` is unique while allowing any number of email/password or admin users with `googleId: null` (or absent).

## Startup Behaviour

`MongoIndexInitializer` validates any existing index on `users.googleId` at startup. It **never** drops indexes automatically; if an incompatible index is found or index creation fails, application startup fails fast.

## Manual Migration / Verification

```bash
mongosh "your-connection-string" docs/db-migrations/users-google-id-index.js
```
