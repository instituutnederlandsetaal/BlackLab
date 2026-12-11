#!/bin/sh

# This script sets the version of the project and commits the changes to git.

VERSION="$1"
if [ -z "$VERSION" ]; then
    echo "Usage: $0 <version>"
    exit 1
fi

if ! echo "$VERSION" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+(-.+)?$'; then
    echo "Invalid version: $VERSION"
    echo "Expected format: <major>.<minor>.<patch>[-<suffix>] (for example: 1.0.0 or 2.1.0-SNAPSHOT)"
    exit 1
fi

if [ -n "$(git status --porcelain)" ]; then
    echo "Git working tree is not clean."
    exit 1
fi

mvn versions:set -DnewVersion="$VERSION" -DgenerateBackupPoms=false
git commit -am "Updated version to $VERSION."
