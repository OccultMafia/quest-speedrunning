#!/usr/bin/env sh
# Builds the core into out/cli and runs the route tool. Needs a JDK 11+ (javac and java on PATH).
#   tools/route-tool.sh test [-v]
#   tools/route-tool.sh compile guides/my-guide.html [-o routes/x.json] [--quest "Name"]
#   tools/route-tool.sh compile https://example.com/guide [--quest "Name"]
#   tools/route-tool.sh validate routes/*.json
#   tools/route-tool.sh registry
set -e
cd "$(dirname "$0")/.."
rm -rf out/cli
mkdir -p out/cli
javac -encoding UTF-8 -d out/cli $(find speedrun/core -name '*.java')
exec java -cp out/cli --source 11 tools/RouteTool.jtool "$@"
