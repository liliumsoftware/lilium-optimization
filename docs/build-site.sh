#!/usr/bin/env bash
# Copyright the original author or authors.
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#
# Builds the website into target/site-pages: the pages (Zensical, strict), the Javadoc under /api/, then checks
# every internal link and asset. Usage, from anywhere:
#
#   docs/build-site.sh            # build and check
#   docs/build-site.sh --serve    # build, check and serve on http://127.0.0.1:8000
#
# Needs JDK 22+ (the checks are a multi-file Java source program) and Zensical from docs/requirements.txt, which is
# a Python package (ZENSICAL may point to the executable).
set -euo pipefail
cd "$(dirname "$0")/.."

zensical=${ZENSICAL:-zensical}
if [[ -z ${ZENSICAL:-} && -x .venv/bin/zensical ]]; then
    zensical=.venv/bin/zensical
fi

# The release shown in dependency snippets: the POM version on a release commit, otherwise the latest release tag.
version=$(sed -n '/<artifactId>lilium-optimization<\/artifactId>/{n;s/.*<version>\(.*\)<\/version>.*/\1/p;q}' pom.xml)
if [[ $version == *-SNAPSHOT ]]; then
    tag=$(git describe --tags --abbrev=0 --match 'v[0-9]*' 2>/dev/null || true)
    version=${tag#v}
fi
export LO_RELEASE=${version:-3.2.0}
echo "Website for release ${LO_RELEASE}"

"$zensical" build --strict --clean

# The Javadoc runs on delomboked sources, generated in prepare-package; "package" writes target/reports/apidocs.
./mvnw -B -ntp -q -DskipTests package
rm -rf target/site-pages/api
cp -r target/reports/apidocs target/site-pages/api

java docs/demo/CheckSite.java target/site-pages

if [[ ${1:-} == --serve ]]; then
    echo "Serving target/site-pages on http://127.0.0.1:8000 (Ctrl+C to stop)"
    jwebserver --bind-address 127.0.0.1 --port 8000 --directory "$PWD/target/site-pages"
fi
