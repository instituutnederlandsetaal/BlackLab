# Creating a BlackLab release

## New release version

We generally work on the `dev` branch (for the next planned release) or 
`backports/5.x` branch (for a point release 
for the last major version, while `dev` is already on the next major version).

First, ensure everything is tested, committed and pushed:

```bash
# If there's any uncommitted changes: test and commit them first, 
# and update site (changelog, etc.)
git checkout dev
mvn clean package
test/run-local.sh
vi site/docs/development/070_changelog.md # update changelog
vi site/docs/development/010_downloads.md # update version info if needed
git commit
git push origin dev
```

To draft a new release, execute the following Bash commands:

```bash
# The version to be released
export BL_RELEASE_VERSION=... # e.g. 5.0.0

# The next snapshot version to set after the release
export BL_SNAPSHOT_VERSION=... # e.g. 5.1.0-SNAPSHOT

# Prepare release
scripts/set-version.sh "$BL_RELEASE_VERSION" # set Maven project version

# Update test/data/saved-responses/test/info/corpus XML.json (version)
# Test, commit and push
# (TODO: remove BL version from response for testing)

# Create tag
git tag -a "v$BL_RELEASE_VERSION"

# Build it so we have the artifacts to upload for the GitHub release
mvn clean package

# Set branch to next SNAPSHOT version
scripts/set-version.sh "$BL_SNAPSHOT_VERSION"

# Push to GitHub
git push origin "v$BL_RELEASE_VERSION"
# (Docker Hub will pick up the new tag and create an image for it automatically)
cd tools/target
zip -r blacklab-tools-$BL_RELEASE_VERSION.zip blacklab*.jar lib/
# Make GitHub release based on tag.
# Add blacklab-server-$BL_RELEASE_VERSION.war and blacklab-tools-$BL_RELEASE_VERSION.zip.
```

## Deploy new release to Maven Central

After doing the above to create the release on GitHub, deploy it to Maven Central:

```bash
# (from the top-level BlackLab repo dir)
git checkout "v$BL_RELEASE_VERSION"
mvn clean deploy -P release     # requires appropriate ~/.m2/settings.xml and signing GPG key
# log into https://central.sonatype.com/publishing and Publish the artifact just deployed
git checkout dev  # (don't forget to switch back to your working branch)
```

## Update Maven project site

BlackLab’s website, https://blacklab.ivdnt.org/ is built using Vitepress. Run `site/deploy.sh` to build and upload the latest version. Obviously requires write access.
