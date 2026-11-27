# E2E Test Fixtures

Deterministic, offline fixtures used by `e2e/run-e2e.ps1`, `e2e/server-e2e.ps1`, and `e2e/artifacts-e2e.ps1`.

## Files

- `sample-16k-mono.wav`
  - Format: RIFF/WAVE PCM (`audio/wav`)
  - Sample rate: `16000` Hz, `16`-bit signed little-endian, `1` channel (mono)
  - Duration: `0.5` seconds (`8000` samples = `16000` bytes PCM payload + `44`-byte header = `16044` bytes total)
  - Signal: `440` Hz sine wave
- `legacy-schema13-backup.json`
  - Legacy v0.2 backup snapshot (`app = "yiqi"`, `format = 1`, `schema = 13`) containing:
    - 1 custom note list (`Work`), 1 filed Markdown note (`Architecture`)
    - 1 unfiled voice note + `sample-16k-mono.wav` attachment (migrates to `ideas`)
    - 1 undated task with subtask (migrates to `ideas`)
    - 1 daily `series` + 1 completed instance (detached/kept) + 1 incomplete instance (cleaned on migration)
- `legacy-schema13-backup.zip`
  - ZIP archive containing `data.json` (`legacy-schema13-backup.json`) and `media/sample-16k-mono.wav` for end-to-end `Backup.importFrom` and media SHA-256 verification.
