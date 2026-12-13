import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path


SCRIPTS = Path(__file__).resolve().parents[1]
BASH = (str(Path(os.environ.get("ProgramFiles", "C:/Program Files")) / "Git/bin/bash.exe")
        if os.name == "nt" else shutil.which("bash"))
FRAME = "com.nuvio.tv.baselineprofile.NuvioFrameMetricsBenchmark"
STARTUP = "com.nuvio.tv.baselineprofile.NuvioStartupBenchmark"
TESTS = [(FRAME, journey + mode) for journey in ("homeScroll", "homeCards", "fastScroll")
         for mode in ("WithBaselineProfile", "WithoutCompilation")] + [(STARTUP, "startupWithBaselineProfile")]


@unittest.skipUnless(BASH and Path(BASH).is_file(), "The benchmark entry point requires Bash")
class BenchmarkResultsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.fixture = self.root / "fixture"
        self.fixture.mkdir()
        self.junit = self.fixture / "TEST-fixture.xml"
        self.metrics = self.fixture / "fixture-benchmarkData.json"
        xml = ET.Element("testsuite")
        results = []
        for cls, name in TESTS:
            ET.SubElement(xml, "testcase", classname=cls, name=name)
            single = {"frameCount": {"median": 12}} if cls == FRAME else {"timeToInitialDisplayMs": {"median": 800}}
            results.append({"name": name, "className": cls, "metrics": single,
                            "sampledMetrics": {"frameDurationCpuMs": {"P50": 14, "P95": 18},
                                               "frameOverrunMs": {"P50": -1.5, "P95": 2}}})
        self.xml = xml
        self.data = {"context": {"build": {"version": {"sdk": 34}}}, "benchmarks": results}
        self.save_fixture()
        self.junit_out = "baselineprofile/build/outputs/androidTest-results/connected/benchmarkRelease"
        self.metric_out = "baselineprofile/build/outputs/connected_android_test_additional_output/benchmarkRelease/connected"
        self.report = self.root / "baselineprofile/build/outputs/perf-metrics.md"
        self.wrapper = self.root / "gradlew"
        self.stub(f'''mkdir -p "{self.junit_out}" "{self.metric_out}"
cp fixture/*.xml "{self.junit_out}/"
for f in fixture/*.json fixture/*.txt; do
  if test -f "$f"; then cp "$f" "{self.metric_out}/"; fi
done
''')

    def save_fixture(self):
        ET.ElementTree(self.xml).write(self.junit, encoding="utf-8")
        self.metrics.write_text(json.dumps(self.data), encoding="utf-8")

    def stub(self, script):
        self.wrapper.write_bytes(("#!/usr/bin/env bash\n" + script).encode("utf-8"))
        self.wrapper.chmod(0o755)

    def command(self, mode):
        env = {**os.environ, "OS": "Linux", "PATH": str(Path(sys.executable).parent) + os.pathsep + os.environ["PATH"]}
        return subprocess.run([BASH, str(SCRIPTS / "perf_baseline.sh"), mode], cwd=self.root, env=env,
                              capture_output=True, text=True)

    def test_complete_run_produces_numeric_report(self):
        result = self.command("metrics")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("| homeScrollWithBaselineProfile | 12 | 14 | 18 | -1.5 | 2 |", self.report.read_text())
        self.assertIn("800 ms", self.report.read_text())

    def test_all_home_skipped_with_startup_passing_is_failure(self):
        for case in list(self.xml)[:-1]:
            ET.SubElement(case, "skipped")
        self.save_fixture()
        result = self.command("benchmark")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("skipped", result.stderr)
        self.assertFalse(self.report.exists())

    def test_one_missing_home_method_is_failure(self):
        self.xml.remove(list(self.xml)[-2])
        self.save_fixture()
        result = self.command("metrics")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fastScrollWithoutCompilation", result.stderr)

    def test_missing_cpu_metric_is_failure(self):
        del self.data["benchmarks"][0]["sampledMetrics"]["frameDurationCpuMs"]
        self.save_fixture()
        result = self.command("benchmark")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("frameDurationCpuMs", result.stderr)

    def test_old_api_reports_unavailable_overrun(self):
        self.data["context"]["build"]["version"]["sdk"] = 30
        for run in self.data["benchmarks"]:
            run["sampledMetrics"].pop("frameOverrunMs")
        self.save_fixture()
        result = self.command("metrics")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("n/a | n/a", self.report.read_text())

    def test_stale_outputs_cannot_satisfy_a_new_run(self):
        self.assertEqual(self.command("metrics").returncode, 0)
        self.assertTrue(self.report.exists())
        self.stub("exit 0\n")
        self.assertNotEqual(self.command("metrics").returncode, 0)
        self.assertFalse(self.report.exists())

    def test_failed_gradle_execution_propagates_its_status(self):
        self.stub("exit 19\n")
        for mode in ("generate-profile", "benchmark", "metrics"):
            with self.subTest(mode=mode):
                self.assertEqual(self.command(mode).returncode, 19)

    def test_text_export_checks_values_on_the_correct_metric_line(self):
        self.metrics.unlink()
        for cls, name in TESTS:
            data = ("frameCount min 10 [median 12]\n"
                    "frameDurationCpuMs P50 14.0, P90 16, P95 18, P99 21\n"
                    "frameOverrunMs P50 -1.5, P90 -1, P95 2, P99 4\n")
            if cls == STARTUP:
                data = "timeToInitialDisplayMs [median 800]"
            path = self.fixture / f"additionaltestoutput.benchmark.message_{cls}.{name}.txt"
            path.write_text(data, encoding="utf-8")
        result = self.command("metrics")
        self.assertEqual(result.returncode, 0, result.stderr)
        path = next(self.fixture.glob("*fastScrollWithBaselineProfile.txt"))
        path.write_text("frameCount [median 12]\nframeDurationCpuMs\nframeOverrunMs P50 5, P95 8")
        result = self.command("metrics")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("frameDurationCpuMs", result.stderr)
