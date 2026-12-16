#!/bin/bash
set -eo pipefail

# Checks whether the Ktor version from the version catalog is in the Maven repository.
# A project released together with Ktor, such as the Ktor Gradle plugin, refers to the new version before it is published,
# and its build can't resolve Ktor until then.
# Sets the parameter to the version if it isn't published yet, so the steps depending on Ktor can be skipped:
#   check_ktor_released <parameter> <version catalog> <Maven repository URL>
check_ktor_released() {
    local parameter=$1 catalog=$2 repo_url=$3 version url code

    version=$(sed -nE 's/^ktor[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' "$catalog" | head -n 1)
    if [[ -z $version ]]; then
        echo "No Ktor version in $catalog, assuming it is available"
        return 0
    fi

    url="${repo_url%/}/io/ktor/ktor-bom/$version/ktor-bom-$version.pom"
    code=$(curl -s -o /dev/null -I --max-time 20 -w '%{http_code}' "$url") || true
    case $code in
        200)
            echo "Ktor $version is released"
            ;;
        404)
            echo "##teamcity[message text='Ktor $version is not released yet, tests are skipped' status='WARNING']"
            echo "##teamcity[buildStatus text='Ktor $version is not released yet, tests are skipped']"
            echo "##teamcity[setParameter name='$parameter' value='$version']"
            ;;
        *)
            # Run the build as usual rather than skip the tests by mistake
            echo "##teamcity[message text='Failed to check whether Ktor $version is released (HTTP $code), assuming it is' status='WARNING']"
            ;;
    esac
}

