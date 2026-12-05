#!/usr/bin/env python3
"""Turn Gradle/Kotlin errors and failed JUnit tests into GitHub annotations.

Usage: annotate.py <build-log> [<dir with junit xml> ...]
Annotations are readable through the check-runs API, so failures can be
diagnosed without downloading logs.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET


def esc(s: str) -> str:
    return s.replace('%', '%25').replace('\r', '').replace('\n', '%0A')


count = 0


def emit(msg, file=None, line=None):
    global count
    if count >= 45:
        return
    count += 1
    loc = ''
    if file:
        loc = f' file={file}' + (f',line={line}' if line else '')
    print(f'::error{loc}::{esc(msg)[:3500]}')


def main():
    root = os.getcwd() + '/'
    logs = [a for a in sys.argv[1:] if os.path.isfile(a)]
    dirs = [a for a in sys.argv[1:] if os.path.isdir(a)]
    log = logs[0] if logs else None
    for path in logs:
        text = open(path, errors='replace').read()
        for m in re.finditer(r'^(?:ERROR|> Task :app:minify\w+ FAILED).*$', text, re.M):
            emit(m.group(0)[:2000])
        for m in re.finditer(r'^e: (?:file://)?(\S+?):(\d+):(\d+) (.*)$', text, re.M):
            emit(m.group(4), m.group(1).replace(root, ''), m.group(2))
        for m in re.finditer(r'^(FAILURE: .*?)(?=^\* Try:|\Z)', text, re.M | re.S):
            emit(m.group(1).strip()[:3000])
        for m in re.finditer(r'(FATAL EXCEPTION.*?)(?=\n\S|\Z)', text, re.S):
            emit('Crash: ' + m.group(1)[:3000])
        for m in re.finditer(r'^INSTRUMENTATION_STATUS: stack=(.*?)(?=^INSTRUMENTATION_STATUS_CODE)', text, re.M | re.S):
            emit('UI test failed: ' + m.group(1)[:3000])
        for m in re.finditer(r'^// CRASH: .*?(?=^// \S|\Z)', text, re.M | re.S):
            emit('Monkey crash: ' + m.group(0)[:3000])
    for d in dirs:
        for f in glob.glob(os.path.join(d, '**', '*.xml'), recursive=True):
            try:
                tree = ET.parse(f)
            except ET.ParseError:
                continue
            for case in tree.iter('testcase'):
                for fail in list(case.iter('failure')) + list(case.iter('error')):
                    body = (fail.get('message') or '') + '\n' + (fail.text or '')
                    emit(f"Test failed: {case.get('classname')}.{case.get('name')}\n{body[:3000]}")
    if count == 0:
        for path in logs:
            emit(f'Failed ({path}), log tail:\n' + open(path, errors='replace').read()[-3000:])


if __name__ == '__main__':
    main()
