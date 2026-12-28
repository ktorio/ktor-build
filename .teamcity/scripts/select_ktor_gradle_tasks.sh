#!/bin/bash
set -euo pipefail

# PR builds have a logical branch such as pull/6151, so prefer their target branch.
branch="${KTOR_PR_TARGET_BRANCH:-${KTOR_BUILD_BRANCH:-}}"
branch="${branch#refs/heads/}"

if [ "$branch" = "qodana-ide-analysis-test" ]; then
    abi_task="apiCheck"
    auth_project=":ktor-client:ktor-client-plugins:ktor-client-auth"
else
    abi_task="checkKotlinAbi"
    auth_project=":ktor-client-auth"
fi

echo "Ktor ABI task: $abi_task; client auth project: $auth_project"
echo "##teamcity[setParameter name='ktor.abiCheckTask' value='$abi_task']"
echo "##teamcity[setParameter name='ktor.clientAuthProject' value='$auth_project']"
