# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.14.0] - 2026-12-10
### Added
- Support for the SCANOSS v3 scan API (`POST /v3/wfp/scan`), selected per `Scanner` with `apiVersion`:
  `AUTO` (default) uses v3 only with an API key (`--key` or `SCANOSS_API_KEY`) against the hosted SCANOSS
  API (the default URL or a `*.scanoss.com` host), and v2 otherwise: the free OSSKB (`api.osskb.org`) and
  self-hosted or custom servers keep v2 unless `V3` is set; `V2` and `V3` force one. The CLI takes `--api-version`.
- v3 scans upload the fingerprints in blocks (`X-Scan-Id`, `Content-Range`; a block over the server's file
  limit is re-split) and poll the scan session until it completes, then look up declared licenses
  (`/v3/licenses`), file license evidence (`/v3/license/evidence`) and copyright evidence
  (`/v3/copyright/evidence`) for the matched components. Results keep the v2 JSON shape, so callers need no change.
- BOM `include` and `ignore` rules and the `ranking_threshold` setting are applied client-side on v3 (the v3
  API takes no SBOM context): a match an include rule claims leads its file with `"status": "identified"`;
  other matches are `"pending"`. Files a path-scoped include rule applies to whose candidates miss the
  declared component are scanned again with every candidate (`max_components=all`); project-wide include rules
  choose among the returned candidates only. `remove`/`replace` rules run as before.
- `maxComponents` (CLI `--max-components`): candidates per match on v3; defaults to 5 when the BOM has include rules.
- CRC64 (CRC-64/XZ) file keys in WFPs (`Winnowing.fileHashType(FileHashType.CRC64)`), used for v3 scans,
  which key files by CRC64. MD5 stays the default for v2. `fh2` is not emitted with CRC64.
- `SCANOSS-Notice` response header support on v2 and v3: each distinct notice (sanitised, at most 10 lines
  and 1000 characters) goes to the `noticeHandler` callback, or is logged as a warning.
- Dependency on `com.scanoss:scanoss-api-types`, the generated v3 API models.

## [0.13.1] - 2026-07-01
### Added
- Added support to load a SCANOSS API key from an environment variable (`SCANOSS_API_KEY`) if available.
### Fixed
- Disabled OkHttp's default read timeout so long-running scans are bounded only by the overall call timeout, preventing premature failures on large payloads.

## [0.13.0] - 2026-02-04
### Added
- Added `file_snippet` scan configuration support in `scanoss.json` for engine tuning parameters (`min_snippet_hits`, `min_snippet_lines`, `honour_file_exts`, `ranking_enabled`, `ranking_threshold`, `skip_headers`, `skip_headers_limit`)
- Added CLI scan configuration options with resolution priority (file_snippet > CLI)
- Added `FileSnippet` class for scan configuration management and resolution
- Scan configuration parameters are now sent as base64-encoded JSON in the `scanoss-settings` HTTP header
- Included `start_line` into wfp file when `skip_header`limit is enabled
### Fixed
- Fixed Javadoc warnings across the codebase

## [0.12.1] - 2026-01-08
### Changed
- Updated slf4j from 2.0.16 to 2.0.17
- Updated commons-codec from 1.17.1 to 1.20.0
- Updated tika-core from 2.9.2 to 3.2.2
- Updated gson from 2.11.0 to 2.13.2
- Updated picocli from 4.7.6 to 4.7.7
- Updated lombok from 1.18.36 to 1.18.42
- Updated jgit from 6.10.0 to 6.10.1

## [0.12.0] - 2025-11-04
### Added
- `calculateOppositeLineEndingHash()` method in `WinnowingUtils` to compute hash with opposite line endings (Unix ↔ Windows)
- FH2 hash included in WFP output format as `fh2=<hash>`
- Support for detecting CRLF (Windows), LF (Unix), and CR (legacy Mac) line endings
### Fixed
- Fixed WFP parsing issue

## [0.11.0] - 2025-05-26
### Added
- Path obfuscation and deobfuscation support for enhanced privacy
- CLI obfuscate option (`--obfuscate`)
- Additional Makefile targets for documentation and linting

## [0.10.1] - 2025-02-20
### Added
- Add support to custom filtering rules
- Change logic on remove rule. Mark file as non match instead of deleting the key.

## [0.10.0] - 2025-02-17
### Added
- Add support to skip rule
- Improve file filtering

## [0.9.0] - 2025-02-03
### Added
- Add support to rules: include & ignore

## [0.8.2] - 2025-01-23
### Changed
- Updates scope on dependencies pom.xml
- Publish workflow

## [0.8.0] - 2025-01-21
### Added
- Added [tagging workflow](.github/workflows/version-tag.yml) to aid release generation
- Added variables `DEFAULT_BASE_URL` and `DEFAULT_BASE_URL2` to separate the scan URL from the scan path
- Adds support to rules: replace & remove

## [0.7.1] - 2024-04-12
### Changed
- Update file and winnowing filters
- Remove filter for '.whl' file extensions
- Added dir extension filter

## [0.7.0] - 2024-04-04
### Added
- Add HPSM support

## [0.6.1] - 2024-04-01
### Changed
- Fixed issue with SBOM ingestion

## [0.6.0] - 2024-03-26
### Changed
- Updated free default URL to now point to `https://api.osskb.org`
- Updated premium default URL to now point to `https://api.scanoss.com`

## [0.5.5] - 2023-10-25
### Fixed
- Fixed issue with `processFileList` file path

## [0.5.4] - 2023-10-23
### Added
- Added extra debug information to scanning

## [0.5.3] - 2023-10-03
### Added
- Added symbolic file check (to skip)

## [0.5.2] - 2023-08-14
### Added
- Added support for manual proxy configuration (`--proxy`)

## [0.5.1] - 2023-08-11
### Added
- Added support for scanning a file list (`scanFileList`)
- Added maven support for GraalVM compilation

## [0.5.0] - 2023-07-26
### Added
- Switched to okhttp for REST communication
- Added custom HTTP certificate support (`customCert`)
  - CLI option: `--ca-cert`
### Fixed
- Fixed issue with null json object printing

## [0.4.0] - 2023-07-07

### Added
- Added long snippet generation check limit (`snippetLimit`)
- Added command line option: `--snippet-limit` to support it

## [0.2.0] - 2023-07-04
### Added
- First pass at the following Classes
  - Fingerprinting ([Winnowing](src/main/java/com/scanoss/Winnowing.java))
  - Scanning ([Scanner](src/main/java/com/scanoss/Scanner.java))
  - REST Interface ([ScanApi](src/main/java/com/scanoss/rest/ScanApi.java))
  - JSON Utils ([JsonUtils](src/main/java/com/scanoss/utils/JsonUtils.java))
- CLI ([CommandLine](src/main/java/com/scanoss/cli/CommandLine.java))

[0.2.0]: https://github.com/scanoss/scanoss.java/compare/v0.0.0...v0.2.0
[0.4.0]: https://github.com/scanoss/scanoss.java/compare/v0.2.0...v0.4.0
[0.5.0]: https://github.com/scanoss/scanoss.java/compare/v0.4.0...v0.5.0
[0.5.1]: https://github.com/scanoss/scanoss.java/compare/v0.5.0...v0.5.1
[0.5.2]: https://github.com/scanoss/scanoss.java/compare/v0.5.1...v0.5.2
[0.5.3]: https://github.com/scanoss/scanoss.java/compare/v0.5.2...v0.5.3
[0.5.4]: https://github.com/scanoss/scanoss.java/compare/v0.5.3...v0.5.4
[0.5.5]: https://github.com/scanoss/scanoss.java/compare/v0.5.4...v0.5.5
[0.6.0]: https://github.com/scanoss/scanoss.java/compare/v0.5.5...v0.6.0
[0.6.1]: https://github.com/scanoss/scanoss.java/compare/v0.6.0...v0.6.1
[0.7.0]: https://github.com/scanoss/scanoss.java/compare/v0.6.1...v0.7.0
[0.7.1]: https://github.com/scanoss/scanoss.java/compare/v0.7.0...v0.7.1
[0.8.0]: https://github.com/scanoss/scanoss.java/compare/v0.7.1...v0.8.0
[0.8.1]: https://github.com/scanoss/scanoss.java/compare/v0.8.0...v0.8.1
[0.9.0]: https://github.com/scanoss/scanoss.java/compare/v0.8.1...v0.9.0
[0.10.0]: https://github.com/scanoss/scanoss.java/compare/v0.9.0...v0.10.0
[0.10.1]: https://github.com/scanoss/scanoss.java/compare/v0.10.0...v0.10.1
[0.11.0]: https://github.com/scanoss/scanoss.java/compare/v0.10.1...v0.11.0
[0.12.0]: https://github.com/scanoss/scanoss.java/compare/v0.11.0...v0.12.0
[0.12.1]: https://github.com/scanoss/scanoss.java/compare/v0.12.0...v0.12.1
[0.13.0]: https://github.com/scanoss/scanoss.java/compare/v0.12.1...v0.13.0
[0.13.1]: https://github.com/scanoss/scanoss.java/compare/v0.13.0...v0.13.1
[0.14.0]: https://github.com/scanoss/scanoss.java/compare/v0.13.1...v0.14.0
