"""Stand-in for yt-dlp used by smoke_test.py."""
import os
import sys
import tempfile
import time

args = sys.argv[1:]


def out(s):
    print(s, flush=True)


if "--print" in args:
    sys.exit(0)
if any("fail" in a for a in args):
    out("ERROR: [youtube] fail123: Video unavailable")
    sys.exit(1)
out("[download] Destination: " + os.path.join(tempfile.gettempdir(), "Great Video.f137.mp4"))
for _ in range(4):
    time.sleep(0.4)
    out("[download]  50.0% of 120.00MiB at 4.2MiB/s ETA 00:05")
out('[Merger] Merging formats into "%s"' % os.path.join(tempfile.gettempdir(), "Great Video.mp4"))
sys.exit(0)
