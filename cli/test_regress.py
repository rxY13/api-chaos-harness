import pytest
from regress import quantities, validate


@pytest.mark.parametrize("low,high,expected", [
    (1, 10, [1, 5, 10]), (2, 4, [2, 3, 4]), (1, 1, [1]),
    (9, 10, [9, 10]), (10, 10, [10]), (3, 7, [3, 5, 7])])
def test_quantities(low, high, expected):
    assert quantities(low, high) == expected


@pytest.mark.parametrize("low,high", [(0, 2), (-1, 1), (3, 2), (1, 11), (11, 11)])
def test_range(low, high):
    with pytest.raises(ValueError):
        quantities(low, high)


@pytest.fixture
def report():
    # A real report exported by the bundled JAR.
    import json
    from pathlib import Path
    html = (Path(__file__).resolve().parents[1] / "docs/report.html").read_text(encoding="utf8")
    return json.JSONDecoder().raw_decode(html.split("const offline = ", 1)[1])[0]


def test_pass(report):
    assert validate(report, 3)


@pytest.mark.parametrize("key,value", [
    ("ms", 3000), ("ms", -1), ("status", 200), ("header", ""), ("ok", False)])
def test_contract(report, key, value):
    report["steps"][-1][key] = value
    assert not validate(report, 3)


@pytest.mark.parametrize("key,value", [
    ("stock", 6), ("approved", 2), ("state", "PENDING")])
def test_inventory(report, key, value):
    report["steps"][-1]["response"][key] = value
    assert not validate(report, 3)

@pytest.mark.parametrize("key", ["summary", "calls", "ops", "ok", "p99ms"])
def test_missing(report, key):
    del report["concurrency"][key]
    assert not validate(report, 3)


@pytest.mark.parametrize("key", ["stock", "sold", "approved", "pending"])
def test_conservation(report, key):
    report["concurrency"]["summary"]["response"][key] += 1
    assert not validate(report, 3)


def test_snapshot(report):
    from regress import summary
    report["steps"][1]["request"] = {"label": "private"}
    report["steps"][2]["ms"] = "private"
    assert "private" not in str(summary(report))


def test_boundary(report):
    report["boundaries"].pop()
    assert not validate(report, 3)


@pytest.mark.parametrize("host", ["127.1", "localhost.example", "127.0.0.2", "[::1]", "localhost:80"])
def test_invalid_address(host):
    from regress import loopback
    with pytest.raises(ValueError):
        loopback(host)


@pytest.mark.parametrize("key", ["ms", "sla"])
def test_bool(report, key):
    report["steps"][0][key] = True
    assert not validate(report, 3)


def test_finite(report):
    report["concurrency"]["ops"] = float("inf")
    assert not validate(report, 3)


def test_limit(monkeypatch):
    import regress
    from unittest.mock import MagicMock
    conn = MagicMock()
    response = conn.getresponse.return_value
    response.status = 200
    response.read.return_value = b"x" * 262145
    monkeypatch.setattr(regress.http.client, "HTTPConnection", lambda *a, **k: conn)
    with pytest.raises(ValueError):
        regress.run(1)
    response.read.assert_called_once_with(262145)
    conn.close.assert_called_once()
