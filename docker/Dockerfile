# =============================================================================
# AI 智能电商优惠系统 - 后端镜像（多阶段构建）
#
# 【构建方式说明 / 重要】
#   * 本机（Windows）开发：请使用仓库自带的 .tools/build.ps1 构建。它固定了
#     IntelliJ 自带 JDK 与 Maven，并走工作区本地仓库（.tools/m2repo）+ 阿里云镜像，
#     不依赖网络中的 Maven 中央仓库。
#        powershell -NoProfile -ExecutionPolicy Bypass -File .tools\build.ps1 package -DskipTests
#     产物：backend/discount-web/target/discount-ai-shop.jar
#   * Docker 内构建：使用 Maven 官方镜像 maven:3.9-eclipse-temurin-17，
#     容器内自带 Maven + JDK17，完全不依赖宿主机工具链（本文件即为此路径）。
#
# 【构建上下文 / 重要】
#   本文件需要 COPY backend/ 下的 6 个模块，因此构建上下文必须是「仓库根目录」，
#   不能是 docker/ 目录。两种调用方式：
#     * 推荐（compose，已配置好）：docker compose -f docker/docker-compose.yml build backend
#     * 手工：
#        docker build -f docker/Dockerfile -t ai-shop-backend:1.0.0 .
#        （在仓库根目录执行，最后的 . 就是上下文）
#
# 【.dockerignore 提示】
#   Docker 只读取「构建上下文根目录」下的 .dockerignore。本仓库的忽略规则写在
#   docker/.dockerignore（因为 docker/ 目录权限受限，未在根目录放置同名文件）。
#   要让规则生效，构建前在仓库根目录执行一次：
#        Copy-Item docker\.dockerignore .dockerignore
#   否则 .tools/、target/、.env 等会被打包进构建上下文（仅影响构建速度与体积，
#   不影响镜像内容，因为运行阶段只从构建阶段拷贝 jar）。
# =============================================================================


# -----------------------------------------------------------------------------
# 阶段 1 / 2：构建（Maven + JDK17，仅用于编译打包，不进最终镜像）
# -----------------------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-17 AS build

WORKDIR /build

# 中文字符集与编码：项目源码含大量中文注释与常量，必须保证 UTF-8 编译
ENV LANG=C.UTF-8 \
    LC_ALL=C.UTF-8 \
    MAVEN_OPTS="-Dfile.encoding=UTF-8 -Dmaven.repo.local=/build/.m2repo"

# --- 第一步：只拷贝 6 个模块的 pom.xml，先单独下载依赖 ---
# 目的：利用 Docker 层缓存。只要 pom 不变，改动 Java 源码不会触发依赖重新下载。
# 注意：父 POM + 6 个模块 POM 一个都不能少，否则 Maven 会因找不到子模块而失败。
#       discount-common / discount-model / discount-dao / discount-service /
#       discount-ai / discount-web
COPY backend/pom.xml                        ./pom.xml
COPY backend/discount-common/pom.xml        ./discount-common/pom.xml
COPY backend/discount-model/pom.xml         ./discount-model/pom.xml
COPY backend/discount-dao/pom.xml           ./discount-dao/pom.xml
COPY backend/discount-service/pom.xml       ./discount-service/pom.xml
COPY backend/discount-ai/pom.xml            ./discount-ai/pom.xml
COPY backend/discount-web/pom.xml           ./discount-web/pom.xml

# 预下载依赖到镜像内的本地仓库（/build/.m2repo）
RUN mvn -B -ntp dependency:go-offline

# --- 第二步：拷贝源码并打包 ---
# 跳过测试：单元测试/集成测试需要真实 MySQL + PostgreSQL，构建阶段不启动数据库容器。
COPY backend/ ./

RUN mvn -B -ntp clean package -DskipTests

# 构建产物校验：finalName 已在 backend/discount-web/pom.xml 中固定为 discount-ai-shop，
# 若此处失败说明打包配置被改动，提前报错比运行期 NoSuchFile 更容易定位。
RUN test -f /build/discount-web/target/discount-ai-shop.jar \
    && ls -lh /build/discount-web/target/discount-ai-shop.jar


# -----------------------------------------------------------------------------
# 阶段 2 / 2：运行（仅 JRE17，镜像更小、攻击面更小）
# -----------------------------------------------------------------------------
FROM eclipse-temurin:17-jre

WORKDIR /app

# 时区与编码：-Duser.timezone / -Dfile.encoding 在 ENTRYPOINT 中显式指定，
# 这里再设 TZ，保证日志时间戳与 Java 时间一致。
ENV TZ=Asia/Shanghai \
    FILE_SANDBOX=/app/data/files

# 只拷贝打包好的可执行 jar（Spring Boot repackage 产物，内嵌 Tomcat 与全部依赖）
COPY --from=build /build/discount-web/target/discount-ai-shop.jar ./app.jar

# 文件沙箱目录：app.file.sandbox-root 默认 ./data/files，相对 WORKDIR /app 即 /app/data/files。
# compose 中会把具名卷挂载到该路径做持久化。
RUN mkdir -p /app/data/files

EXPOSE 8080

# 说明：
#   -XX:MaxRAMPercentage=75  容器内按内存上限的 75% 分配堆，避免被 OOMKilled
#   -Duser.timezone=Asia/Shanghai  时间戳用东八区
#   -Dfile.encoding=UTF-8    中文日志与 SSE 中文输出不乱码
# 注意：本镜像（temurin JRE）不含 curl/wget，因此 compose 中未给 backend 配
# HTTP healthcheck；健康检查请用 GET /actuator/health 或 /api/ai/kb/health 验证。
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-Duser.timezone=Asia/Shanghai","-Dfile.encoding=UTF-8","-jar","app.jar"]
