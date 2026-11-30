# SPDX-License-Identifier: GPL-3.0-or-later
JOBS := $(or $(JOBS),$(shell claude-jobs 2>/dev/null || nproc 2>/dev/null || echo 1))
JAVA_HOME ?= /usr/lib/jvm/java-17-openjdk
ANDROID_HOME ?= $(HOME)/Android/Sdk
export JAVA_HOME ANDROID_HOME
GRADLE := ./gradlew --console=plain --max-workers=$(JOBS)
APK := app/build/outputs/apk/debug/app-debug.apk

.PHONY: help build test lint lint-workflows check probe probe-render test-device bench clean
.NOTPARALLEL:

help:
	@echo "make build   build the debug APKs"
	@echo "make test    run the unit tests, the manifest check and the shader references"
	@echo "make lint    run Android lint and shellcheck"
	@echo "make lint-workflows  check the GitHub Actions workflow"
	@echo "make check   build, test and lint"
	@echo "make probe   run the device probe on the connected phone"
	@echo "make test-device  run the codec device tests on the connected phone"
	@echo "make bench   run the encoder benchmark on this machine"
	@echo "make probe-render  compare the phone's GPU with the Mesa references"

build:
	$(GRADLE) assembleDebug

test: build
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
	$(GRADLE) :core:codec:connectedDebugAndroidTest

bench: build
	JOBS=$(JOBS) bench/build-tools.sh
	python3 -I bench/encoder_bench.py bench/encoder.toml --jobs $(JOBS)

probe-render:
	-$(GRADLE) :core:render:connectedDebugAndroidTest
	mkdir -p build/probe
	$(ANDROID_HOME)/platform-tools/adb logcat -d -v raw -s FructusProbe:I | grep '^{' | tail -n 1 > build/probe/render.jsonl
	python3 -I tools/probe_report.py docs/entwicklung/device-probe-evidence.jsonl build/probe/render.jsonl \
	  --out docs/entwicklung/device-probe.md --evidence docs/entwicklung/device-probe-evidence.jsonl

clean:
	$(GRADLE) clean
