set shell := ["bash", "-euo", "pipefail", "-c"]

default:
    @just --list

setup:
    git config core.hooksPath .githooks

check-fast:
    python3 scripts/check_fast.py

lint:
    ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk} ./gradlew --console=plain :app:lintDebug

test:
    ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk} ./gradlew --console=plain :app:testDebugUnitTest

build:
    ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk} ./gradlew --console=plain :app:compileDebugAndroidTestKotlin :app:assembleDebug :app:assembleRelease

schema-check:
    git diff --exit-code app/schemas/

ael-check:
    ael check --no-daemon --strict

check-full: check-fast lint test build schema-check ael-check
