"""Only virtual ADB calls. Physical delivery is checked separately by quiet_pair.py."""
import json
import threading
import tempfile
import unittest
from unittest.mock import patch, call
import quiet_pair as q


def sample_report(stress=False):
    channels = ([{"channel": "GAP", "dropoutMs": ms} for ms in (400, 640, 800, 960, 1200)]
                if stress else [{"channel": "CLEAN"}, {"channel": "NOISE", "snrDb": 0},
                                {"channel": "ECHO", "echoDelayMs": 28, "echoGain": .55},
                                {"channel": "GAP", "dropoutMs": 40}])
    return {"schema": "mayak.sound.v1", "sampleRateHz": 48000, "digital": [
        {"profile": profile, "highBand": high, "attempts": 3, "exact": 3, "levelPercent": 18,
         "payloadBytes": 10, "samplesPerRun": 276480, "compact": True, **condition}
        for profile, high in (("QUIET", False), ("ULTRA", False), ("ULTRA", True))
        for condition in channels]}


class QuietPairTest(unittest.TestCase):
    def test_isolates_the_physical_pair_from_emulators(self):
        for state in ("offline", "unauthorized"):
            listing = f"List of devices attached\nemulator-5544 device\nr device\nh device\nx {state}\n"
            with patch.object(q, "adb", side_effect=[listing,"realme\n","HONOR\n"]):
                self.assertEqual(q.devices(), {"realme": "r", "honor": "h"})

    def test_requires_an_explicit_emulator_target_for_digital(self):
        with patch.object(q, "adb", return_value="emulator-5566 device\nreal device\n"):
            self.assertEqual(q.devices(True, True), {"emulator": "emulator-5566"})
            self.assertEqual(q.devices(True), {"android": "real"})
            with self.assertRaises(RuntimeError):
                q.devices()

    def test_selects_only_named_emulator_when_several_are_running(self):
        listing = "emulator-5554 device\nemulator-5556 device\nreal device\n"
        with patch.object(q, "adb", return_value=listing):
            with self.assertRaises(RuntimeError):
                q.devices(True, True)
            self.assertEqual(q.devices(True, "emulator-5556"), {"emulator": "emulator-5556"})
            self.assertEqual(q.devices(True), {"android": "real"})

    def test_never_falls_back_to_other_devices_for_invalid_emulator(self):
        listing = "emulator-5554 device\nemulator-5556 offline\nreal device\n"
        with patch.object(q, "adb", return_value=listing):
            for value in ("real", "", "emulator-5556", "emulator-0000", "emulator-5554 extra"):
                with self.subTest(value=value), self.assertRaises(RuntimeError):
                    q.devices(True, value)
            with self.assertRaises(RuntimeError):
                q.devices(False, "emulator-5554")

    def test_rejects_non_matching_pair(self):
        with patch.object(q, "adb", side_effect=["r device\nh device\n","honor","honor"]):
            with self.assertRaises(RuntimeError):
                q.devices()

    def test_runner_rejects_abort_missing_and_extra_tests(self):
        for raw in ("", "OK (0 tests)", "OK (2 tests)", "FAILURES!!!\nOK (1 test)",
                    "OK (1 test)\nINSTRUMENTATION_ABORTED", "Process crashed"):
            with self.assertRaises(RuntimeError):
                q.check_result(raw, "echo")
        q.check_result("Time: 6\nOK (1 test)\n", "echo")

    def test_accepts_complete_digital_matrix_without_requiring_perfect_decoding(self):
        data = sample_report()
        data["digital"][2]["exact"] = 1
        with patch.object(q, "adb", side_effect=["OK (1 test)",json.dumps(data)]), patch("builtins.print"):
            self.assertEqual(q.bench("s"), data)

    def test_requires_the_five_specific_dropout_lengths_for_stress(self):
        data = sample_report(True)
        for row in data["digital"]:
            row["exact"] = 0
        with patch.object(q,"adb",side_effect=["OK (1 test)",json.dumps(data)]), patch("builtins.print"):
            self.assertEqual(data,q.bench("s",True))
        data["digital"][0]["dropoutMs"] = 100
        with patch.object(q,"adb",side_effect=["OK (1 test)",json.dumps(data)]):
            with self.assertRaises(RuntimeError):
                q.bench("s",True)

    def test_rejects_incomplete_duplicated_or_invalid_results(self):
        for case in range(4):
            data = sample_report()
            if case == 0:
                data["digital"].pop()
            elif case == 1:
                data["digital"][0] = data["digital"][1]
            elif case == 2:
                data["digital"][0]["exact"] = 5
            else:
                data["schema"] = "unrelated"
            with patch.object(q, "adb", side_effect=["OK (1 test)",json.dumps(data)]):
                with self.assertRaises(RuntimeError):
                    q.bench("s")

    def test_refuses_results_from_a_different_signal_or_noise_configuration(self):
        for row, key, value in ((0, "compact", False), (0, "payloadBytes", 18), (0, "levelPercent", 50),
                                (0, "samplesPerRun", 276481), (1, "snrDb", 12), (2, "echoGain", .1),
                                (2, "echoDelayMs", 50), (3, "dropoutMs", 120), (0, "exact", True)):
            data = sample_report()
            data["digital"][row][key] = value
            with self.subTest(key=key), self.assertRaises(RuntimeError):
                q.digital_rows(data, False)

    def test_rejects_malformed_android_data_without_starting_a_new_test(self):
        for data in (None, [], {}, dict(sample_report(), sampleRateHz=44100),
                     dict(sample_report(), digital=[None]), dict(sample_report(), digital="")):
            with self.assertRaises(RuntimeError):
                q.digital_rows(data, False)

    def test_no_install_or_microphone_check_in_check_mode(self):
        with patch.object(q, "adb", return_value="x device\n") as adb, \
                patch("sys.argv",["quiet_pair.py","--digital","--check"]), patch("builtins.print"):
            q.main()
            self.assertEqual(adb.call_args_list, [call("devices")])

    def test_both_directions_required_for_two_rounds(self):
        with patch("sys.argv",["quiet_pair.py"]), patch.object(q,"devices",return_value={"realme":"r","honor":"h"}), \
                patch.object(q.pathlib.Path,"is_file",return_value=True), patch.object(q.time,"sleep"), \
                patch.object(q,"adb",return_value="Success android.permission.RECORD_AUDIO: granted=true"), \
                patch.object(q,"run_role") as roles, patch.object(q,"save_report") as report, patch("builtins.print"):
            q.main()
            self.assertCountEqual(roles.call_args_list,
                                  [call("h","echo"),call("r","origin"),call("r","echo"),call("h","origin")])
            rows = report.call_args.args[0]["runs"]
            self.assertEqual(["realme","honor"], [row["origin"] for row in rows])
            self.assertTrue(all(row["passed"] for row in rows))

    def test_extracts_the_source_of_an_error_even_when_the_stack_is_long(self):
        for marker, code in (
            ("No quiet challenge on the receiving phone", "request_missing"),
            ("Missing matching echo", "echo_missing"),
            ("No read receipt for the exact outgoing message", "receipt_missing"),
            ("Chat is not ready", "not_ready"),
            ("Missing matching echo\nINSTRUMENTATION_ABORTED", "runner_error"),
            ("unrecognized assertion", "runner_error"),
        ):
            log = "java.lang.AssertionError: " + marker + "\n" + ("at frame\n" * 400) + "FAILURES!!!"
            with self.assertRaises(q.RoleFailure) as error:
                q.check_result(log, "origin")
            self.assertEqual(error.exception.code, code)
            self.assertNotIn("frame", str(error.exception))

    def test_missing_first_packet_keeps_both_directions_and_fails_the_series(self):
        started = threading.Event()

        def fake_run(serial, role):
            if (serial, role) == ("h", "echo"):
                self.assertTrue(started.wait(3))
                q.check_result("No quiet challenge on the receiving phone", role)
            if (serial, role) == ("r", "origin"):
                started.set()
                q.check_result("Missing matching echo", role)

        with patch.object(q, "run_role", side_effect=fake_run) as roles, patch.object(q.time, "sleep"), \
                patch.object(q, "save_report") as report, patch("builtins.print"):
            with self.assertRaisesRegex(RuntimeError, "ошибки обмена"):
                q.speaker_series({"honor": "h", "realme": "r"}, 2, "realme")
            self.assertEqual(4, roles.call_count)
            report.assert_called_once()
            result = report.call_args.args[0]
            self.assertEqual(2, result["requestedRounds"])
            self.assertEqual(1, result["passedRounds"])
            lost, reverse = result["runs"]
            self.assertEqual("request_missing", lost["responderStatus"])
            self.assertEqual("echo_missing", lost["originStatus"])
            self.assertFalse(lost["passed"])
            self.assertTrue(reverse["passed"])
            self.assertEqual("honor", reverse["origin"])

    def test_missing_read_is_distinct_from_a_missing_reply(self):
        def fake_run(serial, role):
            if role == "origin":
                q.check_result("No read receipt for the exact outgoing message", role)

        with patch.object(q, "run_role", side_effect=fake_run), patch.object(q.time, "sleep"), \
                patch.object(q, "save_report") as report, patch("builtins.print"):
            with self.assertRaisesRegex(RuntimeError, "ошибки обмена"):
                q.speaker_series({"honor": "h", "realme": "r"}, 1, "honor")
            row = report.call_args.args[0]["runs"][0]
            self.assertEqual("receipt_missing", row["originStatus"])
            self.assertEqual("ok", row["responderStatus"])
            self.assertFalse(row["passed"])

    def test_adb_failure_stops_the_series_and_does_not_save_personal_data(self):
        for error, code in [(RuntimeError("unauthorized secret-device"), "runner_error"),
                            (q.subprocess.TimeoutExpired("secret-device", 1), "timeout"),
                            (OSError("secret-device"), "runner_error")]:
            with patch.object(q, "run_role", side_effect=error), patch.object(q.time, "sleep"), \
                    patch.object(q, "save_report") as report, patch("builtins.print"):
                with self.assertRaisesRegex(RuntimeError, "Серия остановлена"):
                    q.speaker_series({"honor": "secret-device", "realme": "r"}, 2, "realme")
                result = report.call_args.args[0]
                self.assertEqual(1, len(result["runs"]))
                self.assertEqual(code, result["runs"][0]["responderStatus"])
                self.assertNotIn("secret-device", json.dumps(result))

    def test_can_start_with_honor_and_alternate_three_times(self):
        with patch("sys.argv", ["quiet_pair.py", "--rounds", "3", "--first", "honor"]), \
                patch.object(q, "devices", return_value={"realme":"r","honor":"h"}), \
                patch.object(q.pathlib.Path, "is_file", return_value=True), patch.object(q.time,"sleep"), \
                patch.object(q, "adb", return_value="Success android.permission.RECORD_AUDIO: granted=true"), \
                patch.object(q, "run_role"), patch.object(q, "save_report") as report, patch("builtins.print"):
            q.main()
            rows = report.call_args.args[0]["runs"]
            self.assertEqual([row["origin"] for row in rows], ["honor", "realme", "honor"])

    def test_invalid_cli_combinations_stop_before_contacting_devices(self):
        for args in (["--emulator"], ["--digital", "--stress"], ["--first", "other"], ["--rounds", "0"],
                     ["--compare", "--check"], ["--compare", "--stress"]):
            with patch("sys.argv", ["quiet_pair.py", *args]), patch.object(q, "adb") as adb, \
                    patch("sys.stderr"), self.assertRaises(SystemExit) as error:
                q.main()
            self.assertEqual(error.exception.code, 2)
            adb.assert_not_called()

    def test_compare_matches_conditions_instead_of_position_and_never_uses_adb(self):
        with tempfile.TemporaryDirectory() as d:
            path = q.pathlib.Path(d)
            data = {"mode": "digital", "results": {"android": sample_report()}}
            (path/"mayak-1.json").write_text(json.dumps(data), encoding="utf-8-sig")
            data["results"]["android"]["digital"][0]["exact"] = 1
            data["results"]["android"]["digital"].reverse()
            (path/"mayak-2.json").write_text(json.dumps(data), encoding="utf-8")
            with patch.object(q.pathlib.Path, "cwd", return_value=path), patch.object(q, "adb") as adb, \
                    patch("sys.argv", ["quiet_pair.py","--compare"]), patch("builtins.print") as output:
                q.main()
                output.assert_any_call("android · 18,00 кГц · без помех · 3/3 → 1/3")
                adb.assert_not_called()

    def test_compare_keeps_initiators_separate_and_counts_complete_rounds_only(self):
        report = {"mode": "speakers", "runs": [
            {"origin":"honor", "responder":"realme", "passed":True},
            {"origin":"realme", "responder":"honor", "passed":False,
             "originStatus":"echo_missing", "responderStatus":"request_missing"},
            {"origin":"honor", "responder":"realme", "passed":False,
             "originStatus":"receipt_missing", "responderStatus":"ok"}]}
        self.assertEqual(q.summary(report), ("speakers", {"Обмен начинает honor": (1,2), "Обмен начинает realme": (0,1)}))
        with self.assertRaises(RuntimeError):
            q.summary(dict(report, requestedRounds=4))
        report["runs"][1]["responderStatus"] = "timeout"
        with self.assertRaises(RuntimeError):
            q.summary(report)

    def test_compare_rejects_mixed_modes_devices_and_duplicate_files(self):
        with tempfile.TemporaryDirectory() as d, patch.object(q, "adb") as adb:
            first, second = [q.pathlib.Path(d)/name for name in ("a.json", "b.json")]
            first.write_text(json.dumps({"mode":"digital", "results":{"android":sample_report()}}))
            for other in ({"mode":"digital", "results":{"emulator":sample_report()}},
                          {"mode":"digital-dropout", "results":{"android":sample_report(True)}},
                          {"mode":"speakers","runs":[]}, {"schema":"mayak.sound.v1"}, []):
                second.write_text(json.dumps(other))
                with self.assertRaises(RuntimeError):
                    q.compare([first,second])
            with self.assertRaises(RuntimeError):
                q.compare([first,first])
            adb.assert_not_called()


if __name__ == "__main__":
    unittest.main()
