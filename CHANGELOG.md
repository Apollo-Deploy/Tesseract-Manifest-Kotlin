# Changelog

## 1.2.0

- Add typed multipart binary file declarations through `multipartFile`.

## 1.0.5

- Treat `kotlinx.serialization.json.JsonElement` and related JSON node types as transport JSON values.
- Prevent kotlinx.serialization implementation types such as `JsonNull` and `JsonLiteral` from leaking into SDK manifests.
- Add regression coverage for `JsonElement` fields and root `JsonNull` schemas.

## 1.0.0

- Removed process termination from manifest export and generation.
- Added manifest-only APIs and a generation-mode helper for skipping infrastructure startup.
- Preserved external model definitions and omitted TypeScript schema packages for non-TypeScript targets.
