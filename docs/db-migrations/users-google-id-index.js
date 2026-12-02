// ===========================================================================
// Migration: users.googleId Partial Unique Index
// Usage: mongosh "your-connection-string" docs/db-migrations/users-google-id-index.js
//
// This script is IDEMPOTENT — safe to run multiple times.
// It does NOT contain connection strings. Pass yours on the command line.
// ===========================================================================

const DB_NAME = "marketplace";
const COLLECTION = "users";
const INDEX_NAME = "googleId_1";
const EXPECTED_FILTER = { googleId: { $type: "string" } };

const mdb = db.getSiblingDB(DB_NAME);
const coll = mdb.getCollection(COLLECTION);

print("=== users.googleId Partial Unique Index Migration ===");
print("");

function isGoogleIdKeyValid(key) {
    return key && Object.keys(key).length === 1 && (key.googleId === 1 || key.googleId === 1.0);
}

function isUniqueTrue(unique) {
    return unique === true || unique === 1;
}

function isFilterValid(filter) {
    return filter && JSON.stringify(filter) === JSON.stringify(EXPECTED_FILTER);
}

const indexes = coll.getIndexes();
let incompatibleFound = false;
let correctFound = false;

for (const idx of indexes) {
    if (idx.key && idx.key.googleId !== undefined) {
        if (isGoogleIdKeyValid(idx.key) && isUniqueTrue(idx.unique) && isFilterValid(idx.partialFilterExpression)) {
            print("[OK] Correct partial unique index '" + idx.name + "' already exists.");
            correctFound = true;
        } else {
            print("[ERROR] Incompatible index on users.googleId detected: " + JSON.stringify(idx));
            incompatibleFound = true;
        }
    }
}

if (incompatibleFound) {
    print("Aborting. Drop the incompatible index manually after resolving duplicates, then re-run this script.");
    quit(1);
}

if (correctFound) {
    print("[DONE] Migration already applied. No changes needed.");
    quit(0);
}

print("Checking for duplicate googleId values...");
const dupes = coll.aggregate([
    { $match: { googleId: { $type: "string" } } },
    { $group: { _id: "$googleId", count: { $sum: 1 } } },
    { $match: { count: { $gt: 1 } } }
]).toArray();

if (dupes.length > 0) {
    print("[ERROR] Duplicate googleId values found! Resolve before migrating:");
    for (const d of dupes) {
        print("  googleId: " + d._id + " (count: " + d.count + ")");
    }
    quit(1);
}
print("[OK] No duplicate googleId values.");

print("Creating partial unique index '" + INDEX_NAME + "'...");
coll.createIndex(
    { googleId: 1 },
    {
        unique: true,
        name: INDEX_NAME,
        partialFilterExpression: EXPECTED_FILTER
    }
);
print("[DONE] Partial unique index '" + INDEX_NAME + "' created.");
