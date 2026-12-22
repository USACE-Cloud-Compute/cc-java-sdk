"""Summarize Gradle XML reports for the GitHub job summary."""

from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET


def changed_lines(base):
    diff = subprocess.check_output(
        ["git", "diff", "--no-renames", "--unified=0", base, "HEAD", "--", "src/main/java"],
        text=True,
    )
    lines = set()
    for line in diff.splitlines():
        if line.startswith("+++ b/"):
            path = line.removeprefix("+++ b/")
        elif match := re.match(r"^@@ -[\d,]+ \+(\d+)(?:,(\d+))? @@", line):
            start, count = match.groups()
            for number in range(int(start), int(start) + int(count or 1)):
                lines.add((path, number))
    return lines


def coverage(covered, total):
    return f"{covered}/{total} ({covered / total:.1%})" if total else "N/A"


def main(base):
    print("## Java 17 verification")
    suites = [ET.parse(path).getroot() for path in Path("build/test-results/test").glob("TEST-*.xml")]
    tests, failures, errors, skipped = (
        sum(int(suite.get(key)) for suite in suites)
        for key in ("tests", "failures", "errors", "skipped")
    )
    print(f"- JUnit: {tests} tests, {failures} failed, {errors} errors, {skipped} skipped")
    if tests == skipped:
        sys.exit("No JUnit tests executed")

    xml = Path("build/reports/jacoco/test/jacocoTestReport.xml")
    if not xml.is_file():
        sys.exit("JaCoCo report missing. Check the Gradle build log.")
    report = ET.parse(xml)
    counter = report.find('counter[@type="LINE"]')
    covered = int(counter.get("covered"))
    total = covered + int(counter.get("missed"))
    print(f"- JaCoCo line coverage: {coverage(covered, total)}")
    if base:
        changed = changed_lines(base)
        hits = []
        for package in report.findall("package"):
            for source in package.findall("sourcefile"):
                path = f"src/main/java/{package.get('name')}/{source.get('name')}"
                for line in source.findall("line"):
                    if (path, int(line.get("nr"))) in changed:
                        hits.append(int(line.get("ci")) > 0)
        print(f"- Changed executable lines: {coverage(sum(hits), len(hits))} (proposed target 80%)")

    if failures or errors:
        sys.exit("JUnit reported failed tests")


if __name__ == "__main__":
    main(sys.argv[1])
