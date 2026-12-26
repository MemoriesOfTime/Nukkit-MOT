# syntax=docker/dockerfile:1

# 运行时 Java 主版本（构建阶段固定 JDK 21，字节码经 release=17 仍为 Java 17）。
# Runtime Java major version (build stage pinned to JDK 21; bytecode stays Java 17 via release=17).
# 字节码是 Java 17，可跑在任何 ≥17 的 JRE 上，因此只需切换 runtime 镜像。
# Bytecode targets Java 17 and runs on any JRE ≥17, so only the runtime image needs to switch.
ARG JAVA_VERSION=21

# ---------- Build stage ----------
# 构建阶段：固定 JDK 21（pom.xml 中 release=17，产物字节码仍是 Java 17）。
# Build stage: pinned to JDK 21 (pom.xml sets release=17, so bytecode stays Java 17).
# 各 runtime 变体共用这一个构建阶段：同一 JDK + 同源码，
# 保证 jar 除 git.properties 外逐字节一致。
# All runtime variants share this single build stage: same JDK + same sources
# keeps the jar byte-identical across variants (modulo git.properties).
FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# initialize 绑定的 dependency:properties 会解析全部项目依赖。保留在普通镜像层中，
# 让 Actions 的 mode=max 缓存跨构建复用 Maven 仓库。
# initialize runs dependency:properties to resolve all project dependencies.
# Keep the Maven repository in a regular layer for Actions to export with mode=max.
COPY pom.xml .
RUN mvn -B initialize -DskipTests

COPY src ./src
RUN mvn -B -nsu clean package -DskipTests

# 可选注入 git 元数据：本地 docker build 没传时用 unknown 占位，
# CI 通过 build-args 传入真实分支与提交，让容器内 JAR 能识别自身版本/分支
# Optional git metadata injection: defaults to "unknown" for local docker build;
# CI passes real branch/commit via build-args so the in-container JAR can self-identify.
ARG GIT_BRANCH=unknown
ARG GIT_COMMIT=unknown

# Docker build context 不含 .git（见 .dockerignore），git-commit-id-plugin 无法生成 git.properties。
# 这里手工写一份 stub 并注入到 shaded JAR 中，格式与插件生成的 properties 文件一致，
# 让 Nukkit.GIT_INFO 能读到 git.branch / git.commit.id.abbrev 等键。
# Build context excludes .git (see .dockerignore), so git-commit-id-plugin can't emit
# git.properties. We write a stub here and inject it into the shaded JAR, matching the
# plugin's properties format so Nukkit.GIT_INFO can read git.branch / git.commit.id.abbrev.
#
# 仅当传入的值是有效 git 标识时才写入对应键：本地 docker build 不传 build-args 时
# GIT_BRANCH/GIT_COMMIT 为 "unknown"，此时省略该键，Nukkit.getVersion()/getBranch()
# 会像无 git.properties 一样返回 "git-null" / "null"，行为与未注入时一致、不产生误导。
# Keys are written only when the arg is a valid git identifier: a local `docker build`
# without build-args leaves them as "unknown", so the keys are omitted and
# Nukkit.getVersion()/getBranch() fall back to "git-null"/"null" exactly as if no
# git.properties existed — no misleading partial state.
RUN set -eu; \
    mkdir -p /tmp/gitinfo && cd /tmp/gitinfo; \
    : > git.properties; \
    [ "$GIT_BRANCH" != "unknown" ] && printf 'git.branch=%s\n' "$GIT_BRANCH" >> git.properties || true; \
    abbrev="$(expr "$GIT_COMMIT" : '\([0-9a-fA-F]\{7\}\)')"; \
    if [ -n "$abbrev" ]; then \
        printf 'git.commit.id.abbrev=%s\n' "$abbrev" >> git.properties; \
        printf 'git.commit.id=%s\n' "$GIT_COMMIT" >> git.properties; \
        printf 'git.commit.id.describe=%s\n' "$GIT_COMMIT" >> git.properties; \
    fi; \
    jar -uf /build/target/Nukkit-MOT-SNAPSHOT.jar git.properties

# ---------- Runtime stage ----------
# 运行阶段：精简 JRE 镜像，版本由 ARG JAVA_VERSION 控制（默认 21，可传 17/25 等）。
# Runtime stage: slim JRE image; version controlled by ARG JAVA_VERSION (default 21, e.g. 17/25).
# ARG 重复声明是因为每个 FROM 开启新阶段，前面的 ARG 不跨阶段保留。
# ARG is re-declared because each FROM starts a fresh stage and prior ARGs don't carry over.
ARG JAVA_VERSION=21
FROM eclipse-temurin:${JAVA_VERSION}-jre

LABEL org.opencontainers.image.title="Nukkit-MOT" \
      org.opencontainers.image.description="Minecraft Bedrock Edition server" \
      org.opencontainers.image.source="https://github.com/MemoriesOfTime/Nukkit-MOT"
# image.version / image.revision 由 docker/metadata-action 在构建时注入

# 服务器数据目录（worlds/ plugins/ players/ server.properties 等均在此生成）
# Server data directory (worlds/, plugins/, players/, server.properties, etc.)
WORKDIR /data

COPY --from=build /build/target/Nukkit-MOT-SNAPSHOT.jar /opt/nukkit-mot/Nukkit-MOT-SNAPSHOT.jar

# 以非 root 用户运行（不显式指定 uid，避免与基础镜像已有用户冲突）
# Run as non-root user (no explicit uid to avoid clashing with base image users)
RUN useradd -r -m nukkit && chown -R nukkit:nukkit /data
USER nukkit

# Bedrock 默认端口：UDP 为 RakNet 游戏，TCP 为 NetherNet HTTP 信令（与 server-port 同号，默认开启）；
# NetherNet 媒体默认也共用 19132/udp（server-udp-ports 默认 19132 = server-port，进程内中继到系统分配的
# 回环内部端口）；钉住独立媒体端口（如 server-udp-ports=19134）时才需另行发布该端口。
# Bedrock default ports: UDP for RakNet gameplay, TCP for the NetherNet HTTP signaling
# (same number as server-port, on by default); NetherNet media shares 19132/udp by default too
# (server-udp-ports defaults to 19132 = server-port, relayed in-process to an OS-assigned
# loopback internal port); a pinned standalone media port (e.g. server-udp-ports=19134)
# is the only case needing that port published as well.
EXPOSE 19132/udp 19132/tcp

VOLUME ["/data"]

ENV JAVA_OPTS=""

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /opt/nukkit-mot/Nukkit-MOT-SNAPSHOT.jar"]
