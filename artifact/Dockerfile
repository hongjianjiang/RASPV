# RASPV artifact: the command line (Scala 3, cli/), both Scala projects, and the pinned solvers.
#
#   docker build -f artifact/Dockerfile -t raspv .        # from the unpacked Zenodo archive, or from
#                                                         # a checkout after git submodule update --init
#   docker run --rm -it raspv bash artifact/smoke.sh      # about 2 minutes
#
# Included solvers: ABC (submodule commit), Kind2 v3.0.0 (release binary) with
# Z3 4.17.0 (built from the pinned commit), Eldarica 2.1 (release jar), Aalta (submodule, patched for current compilers), NuSMV 2.7.1 (release
# binary). Not included: BLACK, Lisa and Lydia (routes black / lisa / lydia),
# whose build (brasp/scripts/ltlf_solvers/install.sh) needs Spot, MONA, CUDD
# and a C++20 LLVM toolchain; those routes report an error in the container.
FROM ubuntu:24.04

ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
RUN apt-get update && apt-get install -y --no-install-recommends \
      openjdk-21-jdk-headless python3 python3-pip git make gcc g++ bison flex \
      zlib1g-dev libreadline-dev curl ca-certificates xz-utils patch \
      libxml2 libedit2 libgmp10 \
    && rm -rf /var/lib/apt/lists/*
RUN curl -fsSL https://github.com/sbt/sbt/releases/download/v1.12.0/sbt-1.12.0.tgz | tar xz -C /opt \
    && ln -s /opt/sbt/bin/sbt /usr/local/bin/sbt
# Z3 4.17.0 for Kind2 and the Horn-clause routes, built from the commit of the binary that
# produced the paper's numbers (Z3Prover/z3 51ae6eec of 2026-03-04, version 4.17.0.0): Z3 has no
# 4.17.0 release on GitHub or PyPI. The tool only runs the z3 binary, not the Python API.
ARG Z3_COMMIT=51ae6eecccb3b4ea9e47261091933da3854cc537
RUN mkdir /tmp/z3 && cd /tmp/z3 && git init -q \
    && git remote add origin https://github.com/Z3Prover/z3.git \
    && git fetch -q --depth 1 origin ${Z3_COMMIT} && git checkout -q FETCH_HEAD \
    && python3 scripts/mk_make.py --prefix=/usr/local \
    && make -C build -j"$(nproc)" install \
    && ldconfig && cd / && rm -rf /tmp/z3 \
    && z3 --version | grep -qx "Z3 version 4.17.0 - 64 bit"
# lark and numpy are for the benchmark scripts and the Python CLI tests, not the tool.
RUN pip3 install --break-system-packages lark==1.3.1 numpy==1.26.4

# The Scala dependencies (sbt 1.11.4 and 1.12.0, sbt-assembly, the Scala 3 compilers, munit,
# cats-parse) in a layer of their own, fetched by compiling an empty object in each of the three
# sbt projects, so that a rebuild after a change to the sources does not download them again.
COPY cli/build.sbt /raspv/cli/
COPY cli/project/build.properties cli/project/plugins.sbt /raspv/cli/project/
COPY brasp/build.sbt /raspv/brasp/
COPY brasp/project/build.properties brasp/project/plugins.sbt /raspv/brasp/project/
COPY crasp/build.sbt /raspv/crasp/
COPY crasp/project/build.properties /raspv/crasp/project/
RUN for p in cli brasp crasp; do \
      mkdir -p /raspv/$p/src/main/scala \
      && echo 'object Prefetch' > /raspv/$p/src/main/scala/Prefetch.scala \
      && (cd /raspv/$p && sbt -batch update compile Test/compile) || exit 1; \
    done \
    && rm -rf /raspv

WORKDIR /raspv

# The solvers come before the rest of the sources, so that a rebuild after a change to RASPV
# reuses them. ABC: the pinned submodule commit.
COPY abc /raspv/abc
RUN make -C abc -j"$(nproc)" ABC_USE_NO_READLINE=1 abc

# Kind2 v3.0.0, the version the kind2/ submodule pins; the CLI finds kind2/bin/kind2.
RUN mkdir -p /tmp/kind2 kind2/bin \
    && curl -fsSL https://github.com/kind2-mc/kind2/releases/download/v3.0.0/kind2-v3.0.0-linux-x86_64.tar.gz \
       | tar xz -C /tmp/kind2 \
    && find /tmp/kind2 -type f -name kind2 -exec cp {} kind2/bin/kind2 \; \
    && chmod +x kind2/bin/kind2 && kind2/bin/kind2 --version

# Eldarica 2.1 for the C-RASP Horn-clause routes; the CLI finds eldarica/eld.
RUN curl -fsSL -o /tmp/eld.zip https://github.com/uuverifiers/eldarica/releases/download/v2.1/eldarica-bin-2.1.zip \
    && python3 -m zipfile -e /tmp/eld.zip . && rm /tmp/eld.zip && chmod +x eldarica/eld \
    && printf '(set-logic HORN)\n(check-sat)\n' | eldarica/eld -in | grep -qx sat

# NuSMV 2.7.1 into nusmv/, where the NuSMV scripts look by default. The release
# binary links libedit.so.0; Ubuntu 24.04 ships the same library as libedit.so.2.
# Fail the build if any shared library is still missing (`NuSMV -h | head` hid that).
RUN mkdir -p /tmp/nusmv nusmv \
    && curl -fsSL https://nusmv.fbk.eu/distrib/2.7.1/NuSMV-2.7.1-linux64.tar.xz | tar xJ -C /tmp/nusmv \
    && cp -R /tmp/nusmv/NuSMV-2.7.1-*/* nusmv/ \
    && libedit="$(ls /usr/lib/*/libedit.so.2 | head -1)" \
    && ln -sf "$libedit" "$(dirname "$libedit")/libedit.so.0" && ldconfig \
    && ! ldd nusmv/bin/NuSMV | grep 'not found' \
    && ! ldd nusmv/bin/ltl2smv | grep 'not found'

COPY . /raspv

# Benchmark data that git does not track. The Zenodo archive contains it; in a git checkout,
# Classic and the literature sets are regenerated (deterministic, checksums in their manifests)
# and FLaRe is fetched from GitHub at its pinned commit (the only step besides the downloads
# above that needs the network).
RUN [ -f benchmarks/learning/classic/dyck-1/train.csv ] || python3 benchmarks/learning/make_classic.py --check
RUN [ -f benchmarks/learning/flare/first/train.csv ] || python3 benchmarks/learning/fetch_flare.py
RUN [ -f benchmarks/literature/data/anbn/train.csv ] || python3 benchmarks/literature/generate.py > /dev/null

# Aalta: MiniSat mkLit fix and a 64 MiB input buffer (the stock 100 kB buffer
# truncates large exported formulas, which aaltaf reports as a syntax error);
# hunks already present in the copied tree are skipped. YYMAXDEPTH raises the
# Bison stack past its 10000 default ("memory exhausted" on deep formulas).
RUN cd aaltaf \
    && (patch -p1 -N -r - < ../brasp/scripts/ltlf_solvers/aaltaf.patch || true) \
    && grep -q "MAXN (1 << 26)" main.cpp \
    && make -j"$(nproc)" FLAG="-I./ -I./minisat/ -D __STDC_LIMIT_MACROS -D __STDC_FORMAT_MACROS -DYYMAXDEPTH=100000000 -std=gnu++98 -w"

# Build the command line (and its tests, so the smoke test needs no downloads), both Scala
# projects and the B-RASP assembly jar once, so runs start warm.
RUN (cd cli && sbt -batch assembly Test/compile) && ./raspv build all && (cd brasp && sbt -batch assembly)

# The COMMANDS.sh files of the recorded results start with `cd $HOME/work/cav27`.
RUN mkdir -p /root/work && ln -s /raspv /root/work/cav27

CMD ["bash"]
