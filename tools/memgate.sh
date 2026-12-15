#!/bin/bash
# C-332: refuse to start a measured launch on a machine that is swapping. Usage: memgate.sh <log-file> [min_avail_gb=6] [max_wait_s=600]
# Exit 0 = go, 1 = still not quiet after the wait. Gate = MemAvailable >= min AND swap-in rate (pswpin pages/s over 10 s) near 0.
# Swap USED is only logged (old pages sit in swap even at rest). The line written to <log-file> is the evidence for the run folder.
log="${1:?log file}"; min_gb="${2:-6}"; max_wait="${3:-600}"; max_in="${MEMGATE_MAX_PSWPIN:-20}"
avail_gb() { awk '/^MemAvailable:/ {printf "%.1f", $2/1048576}' /proc/meminfo; }
swap_gb() { awk '/^SwapTotal:/ {t=$2} /^SwapFree:/ {f=$2} END {printf "%.1f", (t-f)/1048576}' /proc/meminfo; }
pswpin() { awk '$1=="pswpin" {print $2}' /proc/vmstat; }
start=$SECONDS
while :; do
    a=$(pswpin); sleep 10; b=$(pswpin)
    rate=$(( (b - a) / 10 )); av=$(avail_gb); sw=$(swap_gb)
    ok=0; awk -v v="$av" -v m="$min_gb" 'BEGIN {exit !(v >= m)}' && (( rate <= max_in )) && ok=1
    echo "$(date +%T) memgate: MemAvailable ${av} GB, swap used ${sw} GB, pswpin ${rate}/s -> $( ((ok)) && echo go || echo wait)" | tee -a "$log"
    (( ok )) && exit 0
    (( SECONDS - start >= max_wait )) && { echo "$(date +%T) memgate: gave up after ${max_wait} s (need >= ${min_gb} GB available, pswpin <= ${max_in}/s)" | tee -a "$log"; exit 1; }
done
