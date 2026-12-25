from pocketbench import cli


def test_simulate_validate_report_compare(tmp_path, capsys):
    a, b, page = (str(tmp_path / n) for n in ("a.jsonl", "b.jsonl", "r.html"))
    assert cli.main(["simulate", "-o", a, "--decode-tps", "10"]) == 0
    assert cli.main(["simulate", "-o", b, "--decode-tps", "14", "--seed", "2"]) == 0
    assert cli.main(["validate", a, b]) == 0
    assert cli.main(["report", a, "-o", page]) == 0
    assert "<!doctype html>" in (tmp_path / "r.html").read_text().lower()
    capsys.readouterr()
    assert cli.main(["compare", a, b]) == 0
    assert "faster" in capsys.readouterr().out


def test_errors_are_one_line_and_a_nonzero_exit(tmp_path, capsys):
    bad = tmp_path / "bad.jsonl"
    bad.write_text("nope\n")
    assert cli.main(["report", str(bad)]) == 1
    err = capsys.readouterr().err
    assert err.startswith("pocketbench: ") and err.count("\n") == 1


def test_a_missing_file_is_an_error_not_a_traceback(capsys):
    assert cli.main(["validate", "/nope.jsonl"]) == 1
    assert "nope.jsonl" in capsys.readouterr().err
