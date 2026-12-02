#!/bin/bash

agora_sdk_version="${AGORA_SDK_VERSION:-}"
if [ -z "$agora_sdk_version" ]; then
    agora_sdk_version="4.4.32.204"
    case "$(uname -m)" in
    aarch64 | arm64)
        agora_sdk_version="${agora_sdk_version}-aarch64"
        ;;
    esac
fi

if mvn install:install-file -Dfile=libs/agora-sdk.jar -DgroupId=io.agora.rtc -DartifactId=linux-java-sdk -Dversion="$agora_sdk_version" -Dpackaging=jar -Djavadoc=libs/agora-sdk-javadoc.jar; then
    echo "Install local jar to maven repository successfully."
else
    echo "Error: Install local jar to maven repository failed." >&2
    cd "$ORIGINAL_PWD"
    exit 1
fi
