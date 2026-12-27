#!/bin/bash
# Installs the tools of the Table 1 rerun into ~/cav27 (shared home), matching the Mac:
# sbt (launcher; each project fetches its own sbt version), Kind2 v3.0.0 (release binary),
# ABC at bde1659 (the Mac's workspace commit), Z3 4.17.0 (master of 2026-03-05; no release has it).
#SBATCH -p cpu
#SBATCH -c 32
#SBATCH --mem=64G
#SBATCH -t 03:00:00
#SBATCH -J cav27-setup
#SBATCH -o /home/hongjian/cav27/cluster/setup-%j.log
set -euo pipefail
hostname; date -u
cd ~/cav27
W=/tmp/cav27-setup-$USER; mkdir -p $W opt
if [ ! -x opt/sbt/bin/sbt ]; then
  curl -sSL -o $W/sbt.tgz https://github.com/sbt/sbt/releases/download/v1.12.0/sbt-1.12.0.tgz
  tar -xzf $W/sbt.tgz -C opt
fi
if [ ! -x kind2/bin/kind2 ]; then
  curl -sSL -o $W/kind2.tgz https://github.com/kind2-mc/kind2/releases/download/v3.0.0/kind2-v3.0.0-linux-x86_64.tar.gz
  mkdir -p $W/kind2 kind2/bin; tar -xzf $W/kind2.tgz -C $W/kind2
  find $W/kind2 -name kind2 -type f -exec cp {} kind2/bin/kind2 \;
  chmod +x kind2/bin/kind2
fi
kind2/bin/kind2 --version; file kind2/bin/kind2 || true
if [ ! -x abc/abc ]; then
  git clone -q https://github.com/berkeley-abc/abc $W/abc
  (cd $W/abc && git checkout -q bde1659cf7bf2b355624c3599cb58e9b6e474f13 && make -s -j32 ABC_USE_NO_READLINE=1 abc >/dev/null)
  mkdir -p abc; cp $W/abc/abc abc/abc
fi
abc/abc -q 'version'
if [ ! -x opt/z3/bin/z3 ]; then
  git clone -q --shallow-since=2026-01-15 https://github.com/Z3Prover/z3 $W/z3
  cd $W/z3; c=$(git rev-list -1 --before=2026-03-05T23:59:59 HEAD); git checkout -q $c
  echo "z3 commit $c $(git log -1 --format=%cd)"; grep -h -o '4\.[0-9]*\.[0-9]*' scripts/VERSION.txt
  python3 scripts/mk_make.py --prefix=$HOME/cav27/opt/z3 >/dev/null
  cd build; make -s -j32 >/dev/null; mkdir -p ~/cav27/opt/z3/bin; cp z3 ~/cav27/opt/z3/bin/z3; echo $c > ~/cav27/opt/z3/COMMIT
  cd ~/cav27
fi
opt/z3/bin/z3 -version
export PATH=$HOME/cav27/opt/sbt/bin:$HOME/cav27/opt/z3/bin:$PATH
java -version 2>&1 | head -1; javac -version 2>&1 || true
./raspv build brasp && ./raspv build crasp
./raspv --help | head -3
rm -rf $W
date -u; echo SETUP-OK
