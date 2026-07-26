#!/usr/bin/env bash
# Publish com.apollodeploy:tesseract-ktor-manifest to AWS CodeArtifact.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
APIS_DIR="$(cd "$ROOT_DIR/.." && pwd)"
ENV_FILE="${ENV_FILE:-$ROOT_DIR/.env}"

# Match billing/platform: domain apollo-deploy, Maven group com.apollodeploy.
export CODEARTIFACT_DOMAIN="${CODEARTIFACT_DOMAIN:-apollo-deploy}"
export CODEARTIFACT_REPOSITORY="${CODEARTIFACT_REPOSITORY:-apollo-tesseract-sdk}"
export CODEARTIFACT_DOMAIN_OWNER="${CODEARTIFACT_DOMAIN_OWNER:-753668406194}"
export CODEARTIFACT_REPOSITORY_DESCRIPTION="${CODEARTIFACT_REPOSITORY_DESCRIPTION:-Apollo Deploy Tesseract Ktor manifest Maven repository}"
export AWS_PROFILE="${AWS_PROFILE:-apollo-codeartifact-publisher}"
export AWS_REGION="${AWS_REGION:-${AWS_DEFAULT_REGION:-us-east-1}}"

SETUP_SCRIPT="${SETUP_SCRIPT:-}"
if [[ -z "$SETUP_SCRIPT" ]]; then
  for candidate in \
    "$APIS_DIR/apollo-platform-api/scripts/setup-codeartifact-maven-env.sh" \
    "$APIS_DIR/apollo-billing-api/scripts/setup-codeartifact-maven-env.sh"
  do
    if [[ -f "$candidate" ]]; then
      SETUP_SCRIPT="$candidate"
      break
    fi
  done
fi

if [[ -z "${SETUP_SCRIPT:-}" || ! -f "$SETUP_SCRIPT" ]]; then
  echo "Could not find setup-codeartifact-maven-env.sh. Set SETUP_SCRIPT=..." >&2
  exit 1
fi

if [[ -f "$ENV_FILE" ]]; then
  set -a
  # shellcheck source=/dev/null
  source "$ENV_FILE"
  set +a
fi

echo "Building tesseract-ktor-manifest"
(
  cd "$ROOT_DIR"
  # Prefer assemble for publish; tests run separately when needed.
  gradle assemble --no-daemon -q
)

echo "Setting up AWS CodeArtifact Maven environment"
echo "  domain=$CODEARTIFACT_DOMAIN repository=$CODEARTIFACT_REPOSITORY profile=$AWS_PROFILE"
ENV_FILE="$ENV_FILE" bash "$SETUP_SCRIPT"

set -a
# shellcheck source=/dev/null
source "$ENV_FILE"
set +a

if [[ -z "${MAVEN_REPOSITORY_URL:-}" ]]; then
  echo "MAVEN_REPOSITORY_URL is not set after CodeArtifact setup." >&2
  exit 1
fi
if [[ -z "${MAVEN_REPOSITORY_USERNAME:-}" || -z "${MAVEN_REPOSITORY_PASSWORD:-}" ]]; then
  echo "MAVEN_REPOSITORY_USERNAME / MAVEN_REPOSITORY_PASSWORD missing after CodeArtifact setup." >&2
  exit 1
fi

VERSION="$(cd "$ROOT_DIR" && gradle properties --no-daemon -q 2>/dev/null | awk -F': ' '/^version:/ {print $2; exit}')"
VERSION="${VERSION:-1.0.0}"

echo "Publishing com.apollodeploy:tesseract-ktor-manifest:${VERSION} → ${MAVEN_REPOSITORY_URL}"
(
  cd "$ROOT_DIR"
  MAVEN_REPOSITORY_NAME="${MAVEN_REPOSITORY_NAME:-codeartifact}" \
  MAVEN_REPOSITORY_URL="${MAVEN_REPOSITORY_URL}" \
  MAVEN_REPOSITORY_USERNAME="${MAVEN_REPOSITORY_USERNAME}" \
  MAVEN_REPOSITORY_PASSWORD="${MAVEN_REPOSITORY_PASSWORD}" \
  gradle publish --no-daemon
)

echo "Published com.apollodeploy:tesseract-ktor-manifest:${VERSION} to CodeArtifact"
echo "  domain=$CODEARTIFACT_DOMAIN"
echo "  repository=$CODEARTIFACT_REPOSITORY"
