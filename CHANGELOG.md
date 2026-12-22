# Changelog

## 1.1.3 (2026-12-22)

- **Breaking change.** Replace `PayloadAttributes.getAlt1(key, type)` with
  `get(key, type)` and recompile. Existing binaries that invoke the removed
  method will fail with `NoSuchMethodError`. The one-argument `get(key)` remains available.
- Added `PayloadAttributes.get(key, type)` for runtime type checks. Both
  overloads return an empty Optional when the attributes map is null.
- Preserved underlying exceptions when S3 payload reads and file copies fail.
