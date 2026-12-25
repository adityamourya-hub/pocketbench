import pytest

from pocketbench import adb


class FakeAdb:
    """Stands in for the adb executable: answers by matching the arguments."""

    def __init__(self, answers):
        self.answers = answers
        self.calls = []

    def __call__(self, args):
        self.calls.append(args)
        for match, answer in self.answers:
            if match in " ".join(args):
                value = answer.pop(0) if isinstance(answer, list) and len(answer) > 1 else answer
                value = value[0] if isinstance(value, list) else value
                if isinstance(value, Exception):
                    raise value
                return value
        return b""


ONE = b"List of devices attached\nABC123\tdevice\n\n"
END = b'{"t":"end","at_ns":1,"status":"completed","valid":1,"invalid":0,"detail":null}\n'


def test_one_ready_phone_is_used():
    assert adb.Device.find(run=FakeAdb([("devices", ONE)])).serial == "ABC123"


@pytest.mark.parametrize(
    ("listing", "message"),
    [
        (b"List of devices attached\n\n", "No phone"),
        (b"List of devices attached\nA\tunauthorized\n", "allow USB debugging"),
        (b"List of devices attached\nA\tdevice\nB\tdevice\n", "--serial"),
    ],
)
def test_other_situations_explain_what_to_do(listing, message):
    with pytest.raises(adb.AdbError, match=message):
        adb.Device.find(run=FakeAdb([("devices", listing)]))


def test_run_starts_the_plan_and_returns_the_finished_file():
    fake = FakeAdb(
        [
            ("devices", ONE),
            ("am start", b"Starting: Intent\n"),
            ("cat", [b"", b'{"t":"header"}\n', b'{"t":"header"}\n' + END]),
        ]
    )
    device = adb.Device.find(run=fake)
    data = device.run_plan(
        "smoke", "lfm2.5-230m-q4", "s1", allow=["charging"], timeout_s=60, sleep=lambda _: None
    )
    assert data.endswith(END)
    start = next(c for c in fake.calls if "start" in c)
    text = " ".join(start)
    assert "--es plan smoke" in text and "--es model lfm2.5-230m-q4" in text and "--es allow charging" in text


def test_run_gives_up_when_nothing_ever_appears():
    fake = FakeAdb([("devices", ONE), ("am start", b"Starting\n"), ("cat", b"")])
    with pytest.raises(adb.AdbError, match="never started"):
        adb.Device.find(run=fake).run_plan("smoke", "m", "s1", timeout_s=120, sleep=lambda _: None)


def test_a_failed_launch_is_reported():
    fake = FakeAdb([("devices", ONE), ("am start", b"Error: Activity class does not exist.\n")])
    with pytest.raises(adb.AdbError, match="debug build"):
        adb.Device.find(run=fake).run_plan("smoke", "m", "s1", timeout_s=60, sleep=lambda _: None)


@pytest.mark.parametrize("bad", ["../x", "a b", "a;rm", "$(x)", ""])
def test_ids_that_could_reach_a_shell_are_refused(bad):
    device = adb.Device.find(run=FakeAdb([("devices", ONE)]))
    with pytest.raises(adb.AdbError, match="not a valid"):
        device.pull(bad)
    with pytest.raises(adb.AdbError, match="not a valid"):
        device.run_plan("smoke", bad, "s1", timeout_s=1, sleep=lambda _: None)
