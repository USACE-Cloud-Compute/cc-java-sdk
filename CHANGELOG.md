# Changelog

## Unreleased

- Removed `PayloadAttributes.getAlt1(key, type)`. Callers must switch to
  `get(key, type)` and recompile.

- Added `PayloadAttributes.get(key, type)` for runtime type checks. Both
  overloads return an empty Optional when the attributes map is null.
- Preserved underlying exceptions when S3 payload reads and file copies fail.
