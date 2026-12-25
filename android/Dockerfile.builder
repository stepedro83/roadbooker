FROM ghcr.io/cirruslabs/android-sdk:36

# On Apple Silicon (aarch64) hosts, Google's Linux aapt2 binary is x86_64.
# Installing the minimal amd64 runtime lets Docker Desktop's Rosetta execute aapt2
# while keeping Gradle/Kotlin/JDK running natively at full arm64 speed.
RUN apt-get update && apt-get install -y --no-install-recommends \
      libc6-amd64-cross \
      libstdc++6-amd64-cross \
      libgcc-s1-amd64-cross \
      zlib1g-dev \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /lib64 \
    && ln -sf /usr/x86_64-linux-gnu/lib/ld-linux-x86-64.so.2 /lib64/ld-linux-x86-64.so.2 \
    && ln -sf /usr/x86_64-linux-gnu/lib /lib/x86_64-linux-gnu
