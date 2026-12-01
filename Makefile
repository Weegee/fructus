# SPDX-License-Identifier: GPL-3.0-or-later
JOBS := $(or $(JOBS),$(shell claude-jobs 2>/dev/null || nproc 2>/dev/null || echo 1))
JAVA_HOME ?= /usr/lib/jvm/java-17-openjdk
ANDROID_HOME ?= $(HOME)/Android/Sdk
# Robolectric runs the Compose tests on API 37 and needs Java 21 or newer.
FRUCTUS_TEST_JDK ?= $(lastword $(sort $(wildcard /usr/lib/jvm/java-2[1-9]-openjdk /usr/lib/jvm/java-[3-9][0-9]-openjdk)))
export JAVA_HOME ANDROID_HOME FRUCTUS_TEST_JDK
GRADLE := ./gradlew --console=plain --max-workers=$(JOBS)
APK := app/build/outputs/apk/debug/app-debug.apk
RELEASE_APK := app/build/outputs/apk/release/app-release.apk

.PHONY: help build test test-jdk test-host lint lint-workflows check release release-smoke probe probe-render test-device test-frames bench clean
.NOTPARALLEL:

help:
	@echo "make build   build the debug APKs"
	@echo "make test    run the unit and Compose tests, the manifest check and the shader references"
	@echo "make lint    run Android lint and shellcheck"
	@echo "make lint-workflows  check the GitHub Actions workflow"
	@echo "make check   build, test, lint and the shrunk release build"
	@echo "make release build the release APK (signed by CI; FRUCTUS_KEYSTORE selects the key, see docs/development/release.md) and check its certificate"
	@echo "make release-smoke  build the shrunk release APK with the debug key and check it"
	@echo "make probe   run the device probe on the connected phone"
	@echo "make test-device  run the codec and export device tests on the connected phone"
	@echo "make test-frames  measure the frame times of the release-like build on the connected phone"
	@echo "make bench   run the encoder benchmark on this machine"
	@echo "make probe-render  compare the phone's GPU with the Mesa references"

build:
	$(GRADLE) assembleDebug

GRADLE_TEST_TASKS := :core:edit:test testDebugUnitTest

test: build test-jdk
	$(GRADLE) $(GRADLE_TEST_TASKS)
	$(MAKE) --no-print-directory test-host

test-jdk:
	@test -n "$(FRUCTUS_TEST_JDK)" || { echo "make: error: no JDK 21 or newer found for the Compose tests. Install one or set FRUCTUS_TEST_JDK." >&2; exit 1; }

test-host:
	tools/check-manifest.sh $(APK)
	python3 -I -m unittest discover -s tools/tests -t tools
	python3 -m unittest discover -s bench/tests -t bench

lint:
	$(GRADLE) lintDebug
	shellcheck tools/*.sh

lint-workflows:
	actionlint

# One Gradle run for build, tests and lint: Gradle configures the project once and plans all tasks together.
check: test-jdk
	$(GRADLE) assembleDebug $(GRADLE_TEST_TASKS) lintDebug
	$(MAKE) --no-print-directory test-host
	shellcheck tools/*.sh
	$(MAKE) --no-print-directory lint-workflows release-smoke

release:
	@test -n "$(FRUCTUS_KEYSTORE)" || { echo "make: error: FRUCTUS_KEYSTORE is not set, so the APK would be unsigned. See docs/development/release.md." >&2; exit 1; }
	$(GRADLE) :app:assembleRelease
	tools/check-release.sh --cert-sha256 tools/release-cert-sha256.txt $(RELEASE_APK)

# R8 can break what the JVM tests cannot see: build the shrunk APK and check it, signed with the debug key.
release-smoke:
	$(GRADLE) -Pfructus.debugSignRelease=true :app:assembleRelease
	tools/check-release.sh --debug-key $(RELEASE_APK)

probe:
	tools/probe.sh run

test-device:
	$(GRADLE) :core:codec:connectedDebugAndroidTest :app:connectedDebugAndroidTest

# The frame-time gate drives the benchmark build (the release build, debug-signed and profileable) from outside.
test-frames:
	$(GRADLE) :framegate:connectedBenchmarkAndroidTest

bench: build
	JOBS=$(JOBS) bench/build-tools.sh
	python3 -I bench/encoder_bench.py bench/encoder.toml --jobs $(JOBS)

probe-render:
	JOBS=$(JOBS) tools/probe-render.sh

clean:
	$(GRADLE) clean
