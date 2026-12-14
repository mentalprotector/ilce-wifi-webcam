#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
: "$ECJ_JAR"
build=$(mktemp -d)
trap 'rm -rf -- "$build"' EXIT HUP INT TERM
src=camera/src/ilce/qualitylab
java -XX:-UsePerfData -jar "$ECJ_JAR" -1.7 -proc:none -d "$build" "$src"/LocalPairing.java "$src"/Profiles.java "$src"/FrameStream.java "$src"/CapturePacer.java build-helpers/FlowModel.java
java -XX:+UseSerialGC -XX:-UsePerfData -Xmx48m -cp "$build" ilce.qualitylab.FlowModel "$@"
