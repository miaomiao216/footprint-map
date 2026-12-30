#!/bin/bash
set -e
LOCAL=$1; REMOTE=$2
DIR='~/upchunks'
for i in $(seq 1 10); do timeout 30 ~/workspace/tools/ssh-ecs.sh "mkdir -p $DIR" && break; sleep 10; done
rm -f /tmp/chunk_*
split -b 60000 -d -a 3 "$LOCAL" /tmp/chunk_
for f in /tmp/chunk_*; do
  name=$(basename $f)
  LH=$(sha256sum "$f" | cut -d' ' -f1)
  RH=$(timeout 30 ~/workspace/tools/ssh-ecs.sh "sha256sum $DIR/$name 2>/dev/null | cut -d' ' -f1" 2>/dev/null || echo fail)
  if [ "$LH" = "$RH" ]; then echo "skip $name"; continue; fi
  ok=0
  for try in $(seq 1 30); do
    timeout 90 bash -c "base64 -w0 $f | ~/workspace/tools/ssh-ecs.sh 'base64 -d > $DIR/$name'" 2>/dev/null || true
    RH=$(timeout 30 ~/workspace/tools/ssh-ecs.sh "sha256sum $DIR/$name 2>/dev/null | cut -d' ' -f1" 2>/dev/null || echo fail)
    if [ "$LH" = "$RH" ]; then ok=1; echo "ok $name try$try"; break; fi
    echo "retry $name $try"; sleep 8
  done
  [ $ok = 1 ] || { echo CHUNK_FAIL $name; exit 1; }
done
rm -f /tmp/chunk_*
LH=$(sha256sum "$LOCAL" | cut -d' ' -f1)
RH=fail
for i in $(seq 1 10); do
  RH=$(timeout 60 ~/workspace/tools/ssh-ecs.sh "cat $DIR/chunk_* > $REMOTE.part && sha256sum $REMOTE.part | cut -d' ' -f1" 2>/dev/null || echo fail)
  [ "$LH" = "$RH" ] && break; echo "assemble retry $i"; sleep 10
done
echo "local $LH remote $RH"
[ "$LH" = "$RH" ] || { echo HASH_MISMATCH; exit 1; }
for i in $(seq 1 10); do timeout 30 ~/workspace/tools/ssh-ecs.sh "mv $REMOTE.part $REMOTE && rm -rf $DIR && ls -lh $REMOTE" && break; sleep 10; done
