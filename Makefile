# SPDX-License-Identifier: GPL-3.0-or-later
JOBS := $(or $(JOBS),$(shell claude-jobs 2>/dev/null || nproc 2>/dev/null || echo 1))
JAVA_HOME ?= /usr/lib/jvm/java-17-openjdk
ANDROID_HOME ?= $(HOME)/Android/Sdk
# Robolectric runs the Compose tests on API 37 and needs Java 21 or newer.
FRUCTUS_TEST_JDK ?= $(lastword $(sort $(wildcard /usr/lib/jvm/java-2[1-9]-openjdk /usr/lib/jvm/java-[3-9][0-9]-openjdk)))
export JAVA_HOME ANDROID_HOME FRUCTUS_TEST_JDK
GRADLE := ./gradlew --console=plain --max-workers=$(JOBS)
APK := app/build/outputs/apk/debug/app-debug.apk

.PHONY: help build test lint lint-workflows check probe probe-render test-device bench clean
.NOTPARALLEL:

help:
	@echo "make build   build the debug APKs"
	@echo "make test    run the unit and Compose tests, the manifest check and the shader references"
	@echo "make lint    run Android lint and shellcheck"
	@echo "make lint-workflows  check the GitHub Actions workflow"
	@echo "make check   build, test and lint"
	@echo "make probe   run the device probe on the connected phone"
	@echo "make test-device  run the codec and export device tests on the connected phone"
	@echo "make bench   run the encoder benchmark on this machine"
	@echo "make probe-render  compare the phone's GPU with the Mesa references"

build:
	$(GRADLE) assembleDebug

test: build
	@test -n "$(FRUCTUS_TEST_JDK)" || { echo "make: error: no JDK 21 or newer found for the Compose tests. Install one or set FRUCTUS_TEST_JDK." >&2; exit 1; }
	$(GRADLE) :core:edit:test testDebugUnitTest
	tools/check-manifest.sh $(APK)
	python3 -I -m unittest discover -s tools/tests -t tools
	python3 -m unittest discover -s bench/tests -t bench

lint:
	$(GRADLE) lintDebug
	shellcheck tools/*.sh

lint-workflows:
	actionlint

check: build test lint lint-workflows

probe:
	tools/probe.sh run

test-device:
	$(GRADLE) :core:codec:connectedDebugAndroidTest :app:connectedDebugAndroidTest

bench: build
	JOBS=$(JOBS) bench/build-tools.sh
	python3 -I bench/encoder_bench.py bench/encoder.toml --jobs $(JOBS)

probe-render:
	JOBS=$(JOBS) tools/probe-render.sh

clean:
	$(GRADLE) clean
