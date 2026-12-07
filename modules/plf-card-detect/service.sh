#!/system/bin/sh
# PLF Card Detect: poll SP GetCardStatus(SCC0) and MagStripRead over ttyS3 and
# signal the app when an IC card is present or an MS swipe is read.
# Detection only: no card numbers / track data are stored or transmitted;
# only the presence of a complete MS read response is used.
MODDIR=${0%/*}
LOG=$MODDIR/card-detect.log
CAP=/data/local/tmp/plf_card_cap.bin
TTY=/dev/ttyS3
EVDIR=/data/data/com.minho.tossfacewake/files
DIAGDIR=/data/data/com.minho.plfcarddiag/files
echo $$ > $MODDIR/daemon.pid

log() {
  echo "$(date '+%H:%M:%S') $*" >> "$LOG"
}

magiskpolicy --live "allow magisk sysfs file { read open getattr write }" >> "$LOG" 2>&1
magiskpolicy --live "allow magisk serial_device chr_file { read write open getattr }" >> "$LOG" 2>&1

while [ "$(getprop sys.boot_completed)" != "1" ]; do
  sleep 2
done
sleep 2

start_reader() {
  rm -f "$CAP"
  cat $TTY > "$CAP" 2>/dev/null &
  READER_PID=$!
  sleep 1
  printf '\121' > $TTY 2>/dev/null
  sleep 0.3
  printf '\121' > $TTY 2>/dev/null
  sleep 0.5
  printf '\336\000\021\012\030\000\002\014\000\127\101\113\105\137\123\117\125\122\103\105\000\007\000\151\143\143\137\157\156\000\271' > $TTY 2>/dev/null
  sleep 0.5
  printf '\336\001\021\012\030\000\002\014\000\127\101\113\105\137\123\117\125\122\103\105\000\007\000\155\163\162\137\157\156\000\275' > $TTY 2>/dev/null
  sleep 0.5
  printf '\336\002\021\012\030\000\002\014\000\127\101\113\105\137\123\117\125\122\103\105\000\007\000\153\145\171\137\157\156\000\245' > $TTY 2>/dev/null
  sleep 0.5
}

write_event() {
  mkdir -p $EVDIR
  printf '%s' "$(date +%s)" > $EVDIR/.card_event.tmp
  chown $(stat -c %u /data/data/com.minho.tossfacewake) $EVDIR/.card_event.tmp 2>/dev/null
  mv $EVDIR/.card_event.tmp "$EVDIR/$1"
}

# A MagStripRead response with no swipe is a fixed 32-byte payload. A real
# swipe returns a longer payload (track fields present), so any complete
# 1201 frame with payload length > 32 in the recent capture is a hit.
ms_hit() {
  SZ=$(wc -c < "$CAP" 2>/dev/null)
  [ -z "$SZ" ] && return 1
  [ "$SZ" -lt 39 ] && return 1
  SKIP=$((SZ - 512))
  [ $SKIP -lt 0 ] && SKIP=0
  HEX=$(dd if=$CAP bs=1 skip=$SKIP count=$((SZ - SKIP)) 2>/dev/null | od -An -tx1 -v | tr -d ' \n')
  [ -z "$HEX" ] && return 1
  R=$(printf '%s\n' "$HEX" | awk '
    function hv(c) { return index("0123456789abcdef", c) - 1 }
    {
      s = $0; n = length(s) / 2; hit = 0
      for (i = 1; i <= n; i++) {
        b[i] = hv(substr(s, (i - 1) * 2 + 1, 1)) * 16 + hv(substr(s, (i - 1) * 2 + 2, 1))
      }
      for (i = 1; i + 8 <= n; i++) {
        if (b[i] == 222 && b[i + 2] == 18 && b[i + 3] == 1 && b[i + 6] == 1 && b[i + 7] == 7 && b[i + 8] == 4) {
          len = b[i + 4] + b[i + 5] * 256
          if (len > 32 && i + len + 6 <= n) hit = 1
        }
      }
      print hit
    }')
  [ "$R" = "1" ]
}

# Diagnostic log for the separate reader-diagnostic app. Non-sensitive
# fields only (presence status, MS return code, payload/field lengths).
diag_log() {
  [ -d /data/data/com.minho.plfcarddiag ] || return 0
  mkdir -p $DIAGDIR 2>/dev/null
  DUID=$(stat -c %u /data/data/com.minho.plfcarddiag 2>/dev/null)
  [ -z "$DUID" ] && return 0
  chown $DUID $DIAGDIR 2>/dev/null
  printf '%s %s\n' "$(date '+%H:%M:%S')" "$1" >> $DIAGDIR/diag_log.txt
  chown $DUID $DIAGDIR/diag_log.txt 2>/dev/null
  SZ=$(wc -c < $DIAGDIR/diag_log.txt 2>/dev/null)
  if [ "$SZ" -gt 65536 ]; then
    tail -c 32768 $DIAGDIR/diag_log.txt > $DIAGDIR/.diag.tmp 2>/dev/null
    chown $DUID $DIAGDIR/.diag.tmp 2>/dev/null
    mv $DIAGDIR/.diag.tmp $DIAGDIR/diag_log.txt 2>/dev/null
  fi
}

# Prints "<retcode>|<payload len>|<field lens csv>" for the latest complete
# MagStripRead hit frame in the recent capture. No track contents are used.
ms_diag_parse() {
  SZ=$(wc -c < "$CAP" 2>/dev/null)
  [ -z "$SZ" ] && return 1
  SKIP=$((SZ - 512))
  [ $SKIP -lt 0 ] && SKIP=0
  HEX=$(dd if=$CAP bs=1 skip=$SKIP count=$((SZ - SKIP)) 2>/dev/null | od -An -tx1 -v | tr -d ' \n')
  [ -z "$HEX" ] && return 1
  printf '%s\n' "$HEX" | awk '
    function hv(c) { return index("0123456789abcdef", c) - 1 }
    {
      s = $0; n = length(s) / 2; out = ""
      for (i = 1; i <= n; i++) {
        b[i] = hv(substr(s, (i - 1) * 2 + 1, 1)) * 16 + hv(substr(s, (i - 1) * 2 + 2, 1))
      }
      for (i = 1; i + 8 <= n; i++) {
        if (b[i] == 222 && b[i + 2] == 18 && b[i + 3] == 1 && b[i + 6] == 1 && b[i + 7] == 7 && b[i + 8] == 4) {
          len = b[i + 4] + b[i + 5] * 256
          if (len > 32 && i + len + 6 <= n) {
            ret = b[i + 10] + b[i + 11] * 256 + b[i + 12] * 65536 + b[i + 13] * 16777216
            pos = i + 8; lens = ""
            for (f = 0; f < 7; f++) {
              fl = b[pos] + b[pos + 1] * 256
              lens = lens (f ? "," : "") fl
              pos += fl + 2
            }
            out = ret "|" len "|" lens
          }
        }
      }
      print out
    }'
}

echo 1 > /sys/class/sunmi/base/sp_reset
i=0
while [ $i -lt 25 ]; do
  v=$(cat /sys/class/sunmi/base/sp_event 2>/dev/null)
  if [ "$v" = "1" ]; then
    break
  fi
  sleep 0.2
  i=$((i + 1))
done
printf 'icc_on' > /sys/class/sunmi/base/sp_misc
printf 'msr_on' > /sys/class/sunmi/base/sp_misc
stty -F $TTY 921600 raw -echo -ixon -ixoff -crtscts 2>/dev/null
start_reader

SEQ=3
STATE=init
MS_STATE=0
log "daemon started"
while true; do
  CS=$((0xDE ^ SEQ ^ 0x12 ^ 0x0A ^ 0x08 ^ 0x01 ^ 0x05 ^ 0x53 ^ 0x43 ^ 0x43 ^ 0x30))
  SEQ_OCT=$(printf '\\%03o' $SEQ)
  CS_OCT=$(printf '\\%03o' $CS)
  eval "printf '\\336$SEQ_OCT\\022\\012\\010\\000\\001\\005\\000\\123\\103\\103\\060\\000$CS_OCT' > $TTY"
  SEQ=$(( (SEQ + 1) % 256 ))
  sleep 0.3
  SZ=$(wc -c < "$CAP" 2>/dev/null)
  [ -z "$SZ" ] && SZ=0
  if [ "$SZ" -gt 1048576 ]; then
    kill $READER_PID 2>/dev/null
    sleep 1
    start_reader
    SEQ=3
    STATE=init
    MS_STATE=0
    continue
  fi
  if [ "$SZ" -ge 15 ]; then
    TAIL=$(dd if=$CAP bs=1 skip=$((SZ - 15)) count=15 2>/dev/null | od -An -tx1 | tr -d ' \n')
    case $TAIL in
      de??120a*)
        PAY4=$(echo $TAIL | cut -c21-28)
        if [ "$PAY4" = "00000000" ]; then
          if [ "$STATE" != "present" ]; then
            log "card present tail=$TAIL"
            diag_log "IC present status=0"
            STATE=present
          fi
          write_event card_event.txt
        else
          if [ "$STATE" = "present" ]; then
            diag_log "IC removed status=-12001"
          fi
          STATE=absent
        fi
        ;;
    esac
  fi
  CS=$((213 ^ SEQ))
  SEQ_OCT=$(printf '\\%03o' $SEQ)
  CS_OCT=$(printf '\\%03o' $CS)
  eval "printf '\\336$SEQ_OCT\\022\\001\\023\\000\\003\\004\\000\\117\\000\\000\\000\\004\\000\\050\\000\\000\\000\\004\\000\\153\\000\\000\\000$CS_OCT' > $TTY"
  SEQ=$(( (SEQ + 1) % 256 ))
  sleep 0.3
  if ms_hit; then
    if [ "$MS_STATE" != "present" ]; then
      log "ms swipe detected"
      INFO=$(ms_diag_parse)
      if [ -n "$INFO" ]; then
        RET=$(echo $INFO | cut -d'|' -f1)
        MLEN=$(echo $INFO | cut -d'|' -f2)
        LENS=$(echo $INFO | cut -d'|' -f3)
        diag_log "MS hit ret=$RET payload=$MLEN fields=$LENS"
      else
        diag_log "MS hit"
      fi
      MS_STATE=present
    fi
    write_event card_event_ms.txt
  else
    MS_STATE=absent
  fi
  sleep 0.4
done
