#!/bin/bash
# Compiles brasp and crasp once (raspv caches their classpaths in */target/rasp-cli-classpath.json).
#SBATCH -p cpu
#SBATCH -c 8
#SBATCH --mem=32G
#SBATCH -t 01:00:00
#SBATCH -J cav27-build
#SBATCH -o /home/hongjian/cav27/cluster/logs/build-%j.log
source "$HOME/cav27/cluster/env.sh"
java -version 2>&1 | head -1; z3 -version; kind2 --version 2>/dev/null || $KIND2_BIN --version; $ABC_BIN -q version
./raspv build brasp && ./raspv build crasp && note BUILD-OK
