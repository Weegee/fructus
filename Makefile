# SPDX-License-Identifier: GPL-3.0-or-later
JOBS := $(or $(JOBS),$(shell claude-jobs 2>/dev/null || nproc 2>/dev/null || echo 1))
JAVA_HOME ?= /usr/lib/jvm/java-17-openjdk
ANDROID_HOME ?= $(HOME)/Android/Sdk
export JAVA_HOME ANDROID_HOME
GRADLE := ./gradlew --console=plain --max-workers=$(JOBS)
APK := app/build/outputs/apk/debug/app-debug.apk

.PHONY: help build test lint lint-workflows check probe clean
.NOTPARALLEL:

help:
	@echo "make build   build the debug APKs"
	@echo "make test    run the unit tests and the manifest check"
	@echo "make lint    run Android lint and shellcheck"
	@echo "make lint-workflows  check the GitHub Actions workflow"
	@echo "make check   build, test and lint"
	@echo "make probe   run the device probe on the connected phone"

build:
	$(GRADLE) assembleDebug

test: build
	$(GRADLE) :core:edit:test testDebugUnitTest
	tools/check-manifest.sh $(APK)
	python3 -I -m unittest discover -s tools/tests -t tools

lint:
	$(GRADLE) lintDebug
	shellcheck tools/*.sh

lint-workflows:
	actionlint

check: build test lint lint-workflows

probe:
	tools/probe.sh run

clean:
	$(GRADLE) clean
