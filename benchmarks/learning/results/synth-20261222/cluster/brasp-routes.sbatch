#!/bin/bash
# After synth.sbatch: the four B-RASP routes (ABC circuit, ABC one-variable, NuSMV BDD on both) on every
# fitting round-1 B-RASP program and every final B-RASP program, as crosscheck-20261221 did on the Mac,
# into results/brasp-routes-20261222. NuSMV 2.7.1 is the release binary; it links libedit.so.0, which
# Debian ships as libedit.so.2 (nusmv/compat holds the link, as artifact/Dockerfile does).
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 24:00:00
#SBATCH -J cav27-brasp-routes
#SBATCH -o /home/hongjian/cav27/cluster/logs/brasp-routes-%j.log
source "$HOME/cav27/cluster/env.sh"
export LD_LIBRARY_PATH="$HOME/cav27/nusmv/compat"
note start
python3 $L/crosscheck_brasp_routes.py --all-sets --out $L/results/brasp-routes-20261222 > $L/results/brasp-routes-20261222.log 2>&1
note "rc=$?"; mv $L/results/brasp-routes-20261222.log $L/results/brasp-routes-20261222/log.txt
