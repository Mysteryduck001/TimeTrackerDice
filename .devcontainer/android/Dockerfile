FROM mcr.microsoft.com/devcontainers/java:3.1.9-21-bookworm

ENV ANDROID_HOME=/opt/android-sdk
ENV PATH="${PATH}:${ANDROID_HOME}/platform-tools:${ANDROID_HOME}/cmdline-tools/latest/bin"

COPY install-sdk.sh /tmp/
RUN sh /tmp/install-sdk.sh && chown -R vscode:vscode "$ANDROID_HOME"

# Mount points of the volumes, so that they are owned by the user.
RUN install -d -o vscode -g vscode /home/vscode/.gradle /home/vscode/.android
