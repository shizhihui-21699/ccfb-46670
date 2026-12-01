#!/bin/bash
# 编译并启动载重平衡服务
set -e
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p out
javac -encoding UTF-8 -d out $(find src -name '*.java')
exec java -cp out com.airline.loadsheet.Main
