"""Portable helpers for independent, immutable golden corpus generators."""
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError


def corpus_zone(key: str) -> ZoneInfo:
    """Use IANA rules, never substitute fixed offsets for missing time zones."""
    try:
        return ZoneInfo(key)
    except ZoneInfoNotFoundError as exc:
        raise SystemExit(
            f"IANA time zone unavailable: {key}. Install the test dependency "
            "with the same Python interpreter: python -m pip install -r requirements-test.txt. "
            "On Linux, ensure the system tzdata package is installed as well. "
            "No golden fixture was regenerated."
        ) from exc


def canonical_fixture_bytes(content: bytes) -> bytes:
    """Normalize CRLF only; reject stray carriage returns and all other edits."""
    normalized = content.replace(b'\r\n', b'\n')
    if b'\r' in normalized:
        raise ValueError('Unexpected bare carriage return in fixture')
    return normalized


def verify_fixture(path: Path, expected: bytes) -> None:
    """Check canonical LF bytes without ever writing to the fixture."""
    if not path.is_file():
        raise SystemExit(f'MISSING: {path}. Restore the versioned golden fixture.')
    try:
        actual = canonical_fixture_bytes(path.read_bytes())
    except ValueError as exc:
        raise SystemExit(f'INVALID: {path}: {exc}') from exc
    if actual != expected:
        raise SystemExit(f'OUT OF DATE: {path}. Review the differences; do not regenerate blindly.')
