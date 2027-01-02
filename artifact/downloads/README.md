On 2 January 2027, nusmv.fbk.eu answered automated downloads with a browser check, so the Dockerfile could not
download NuSMV by itself. If that happens, before building the image, download `NuSMV-2.7.1-linux64.tar.xz` with a browser from
<https://nusmv.fbk.eu/downloads.html> and put it, or its unpacked content as `nusmv/`, into this folder. The
Dockerfile checks the SHA-256 sums of the two programs. Git ignores both; the image on Zenodo already contains NuSMV.
