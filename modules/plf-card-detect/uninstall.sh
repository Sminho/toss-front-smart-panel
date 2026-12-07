#!/system/bin/sh
MODDIR=${0%/*}
if [ -f "$MODDIR/daemon.pid" ]; then
  kill $(cat "$MODDIR/daemon.pid") 2>/dev/null
fi
killall cat 2>/dev/null
exit 0
