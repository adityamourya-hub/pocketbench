import json

import pytest

from pocketbench import session, stats


def test_reads_a_complete_session(baseline_file):
    loaded = session.load(baseline_file)
    assert loaded.header["plan_id"] == "baseline"
    assert loaded.model["backend"]
    assert len(loaded.trials) == 30
    assert loaded.status == "completed"
    assert loaded.problems == []


def test_a_truncated_last_line_is_reported_but_does_not_stop_the_reader(baseline_file):
    lines = baseline_file.read_text().splitlines()
    baseline_file.write_text("\n".join(lines[:-1]) + '\n{"t":"trial","id":"p6')
    loaded = session.load(baseline_file)
    assert loaded.status == "incomplete"
    assert any("cut off" in p for p in loaded.problems)


def test_garbage_in_the_middle_is_an_error_because_the_file_was_altered(baseline_file):
    lines = baseline_file.read_text().splitlines()
    lines.insert(3, "not json")
    baseline_file.write_text("\n".join(lines))
    with pytest.raises(session.SessionError, match="line 4"):
        session.load(baseline_file)


def test_an_unknown_schema_version_is_refused(baseline_file):
    lines = baseline_file.read_text().splitlines()
    header = json.loads(lines[0])
    header["schema"] = 99
    baseline_file.write_text("\n".join([json.dumps(header), *lines[1:]]))
    with pytest.raises(session.SessionError, match="schema version 99"):
        session.load(baseline_file)


@pytest.mark.parametrize("content", ["", "\n", '{"t":"end"}\n'])
def test_a_file_without_a_header_is_not_a_session(tmp_path, content):
    path = tmp_path / "x.jsonl"
    path.write_text(content)
    with pytest.raises(session.SessionError, match="header"):
        session.load(path)


def test_a_missing_field_names_the_line_and_the_field(baseline_file):
    lines = baseline_file.read_text().splitlines()
    index = next(i for i, line in enumerate(lines) if '"t": "trial"' in line or '"t":"trial"' in line)
    trial = json.loads(lines[index])
    del trial["wall_ns"]
    lines[index] = json.dumps(trial)
    baseline_file.write_text("\n".join(lines))
    with pytest.raises(session.SessionError, match=rf"line {index + 1}.*wall_ns"):
        session.load(baseline_file)


def test_a_crash_record_explains_an_unfinished_run(baseline_file):
    lines = baseline_file.read_text().splitlines()[:-1]
    lines.append(json.dumps({"t": "crash", "reason": "low_memory", "description": None}))
    baseline_file.write_text("\n".join(lines))
    assert session.load(baseline_file).status == "crashed: low_memory"


def test_simulated_sessions_match_the_published_schema(repo, baseline_file, sustained_file):
    jsonschema = pytest.importorskip("jsonschema")
    schema = json.loads((repo / "schema/session.schema.json").read_text())
    validator = jsonschema.Draft202012Validator(schema)
    for path in (baseline_file, sustained_file):
        for number, line in enumerate(path.read_text().splitlines(), 1):
            errors = [e.message for e in validator.iter_errors(json.loads(line))]
            assert not errors, f"{path.name}:{number}: {errors}"


def test_reads_what_the_app_writes(repo):
    """The file is produced by the Kotlin code; see ExampleSessionTest."""
    path = repo / "schema/examples/engine_double.jsonl"
    loaded = session.load(path)
    assert loaded.status == "completed"
    result = stats.analyse(loaded)
    assert result.baseline[0].decode.median == pytest.approx(10)
    assert result.excluded == {"short_output": 1}

    jsonschema = pytest.importorskip("jsonschema")
    validator = jsonschema.Draft202012Validator(json.loads((repo / "schema/session.schema.json").read_text()))
    for line in path.read_text().splitlines():
        validator.validate(json.loads(line))
