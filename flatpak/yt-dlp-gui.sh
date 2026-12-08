#!/bin/sh
export TCL_LIBRARY=/app/lib/tcl8.6
export TK_LIBRARY=/app/lib/tk8.6
exec python3 /app/share/yt-dlp-gui/yt_dlp_gui.pyw "$@"
