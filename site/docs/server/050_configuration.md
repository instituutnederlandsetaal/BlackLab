# Configuration file

BlackLab Server settings can be configured in a configuration file usually named `blacklab-server.yaml`.

## YAML vs. JSON

This file can be in YAML or JSON format. On this page, we will use the YAML format (as it allows comments and is arguably more readable), but it the two can be easily converted back and forth (for example [here](https://www.json2yaml.com/)). Just be sure to use the `.json` extension for JSON and `.yaml` or `.yml` for YAML.

## Config file locations

Where should this file (or files) be located? BlackLab looks for them in the following places:

- the directory specified in `$BLACKLAB_CONFIG_DIR`, if this environment variable was defined
- `$HOME/.blacklab`
- `/etc/blacklab`

In addition, BlackLab Server will also look for `blacklab-server.yaml` in the directory where the .war file is located, e.g. `/usr/share/tomcat/webapps`.

More about the configuration directory [here](/server/#configuration-directory).

## Minimal config file

Here's a minimal configuration file for BlackLab Server. Name it `blacklab-server.yaml` and place it in one of the locations mentioned above, e.g. `/etc/blacklab`.

```yaml
---
configVersion: 2

# Where corpora (indexes) can be found
# (list directories whose subdirectories are corpora, or directories containing a single corpus)
indexLocations:
- /data/index
```

This simply tells BlackLab Server where to find its corpora. In this case, it will either expect `/data/index` to be a corpus, or will expect `/data/index/` to contain subdirectories that are corpora.

## Config file reference

Here we take a look at individual sections of the configuration file.

Note that you don't need all sections in your configuration file! Start with a minimal config file and only add those
sections where you want to change the default settings.

Here, the sections are ordered roughly from most important to least important.

### Corpora locations

The top-level settings in `blacklab-server` (i.e. not part of a section) determine where BlackLab Server can find its corpora (indexes).

```yaml
# Must be set to 2 at the moment.
configVersion: 2

# Where corpora (indexes) can be found
# (list directories whose subdirectories are corpora, or directories containing a single corpus)
indexLocations:
- /data/index

# Directory containing each users' private corpora
# (only works if you've configured an authentication system, see below)
userIndexes: /data/user-index
```

### Search

This controls how BlackLab searches your corpora.
Note that these are BlackLab defaults, _not_ the defaults for the BlackLab Server parameters.
See the [parameters](#parameters) section for those.

```yaml
# Defaults for searching
search:

    # Collator to use for sorting, grouping, etc.
    # (default: language: en)
    collator:
        language: nl   # required
        country: NL    # optional
        #variant: x     # optional

    # Default number of words around hit.
    # (default: 5)
    contextSize: 5

    # The default maximum number of hits to retrieve (and use for sorting, grouping, etc.).
    # -1 means no limit, but be careful, this may stress your server.
    # (default: no limit)
    maxHitsToRetrieve: 1000000
    
    # The default maximum number of hits to count.
    # -1 means no limit, but be careful, this may stress your server.
    # (default: no limit)
    maxHitsToCount: -1
``` 

(this section can also occur in `blacklab.yaml`, to apply to QueryTool; see [Configuring other tools](#configuring-other-tools))

::: details Advanced search settings

You probably won't need to change these settings, but they are available for advanced users:

```yaml
search:
    # (...above settings...)

    # How eagerly to apply "forward index matching" to certain queries
    # [advanced technical setting; don't worry about this unless you want to experiment]
    # [if you want to disable forward index matching, which may be beneficial
    #  if you corpora are small and your query volume is high, set this to 0]
    # (default: 900)
    fiMatchFactor: 900

    # Enable result sets larger than 2^31?
    # If you don't need this, you can disable it for slightly better performance.
    # (default: true)
    enableHugeResultSets: true

```

:::

### Parameters

This section configures the default values and maximum values for various (`GET`/`POST`) parameters that can be used in search requests.

```yaml
# Defaults and maximum values for parameters
# (NOTE: some values will affect server load)
parameters:

    # What REST API version to attempt compatibility with.
    # Valid values are: 3, 4, current, experimental.
    # (default: current, i.e. 4 for BlackLab 4.x)
    api: current

    # Are searches case/accent-sensitive or -insensitive by default?
    defaultSearchSensitivity: insensitive

    # The maximum number of hits to process (return as results, and 
    # use for sorting, grouping, etc.). -1 means no limit.
    # ("maxretrieve" parameter)
    # (higher values will put more stress on the server)
    # (defaults: 5000000 / 5000000)
    processHits:
        default: 1000000
        max: 2000000

    # The maximum number of hits to count. -1 means no limit.
    # ("maxcount" parameter)
    # (higher values will put more stress on the server)
    # (defaults: 10000000 / 10000000)
    countHits:
        default: -1
        max: 10000000

    # Number of results per page ("number" parameter). -1 means no limit.
    # (a very high max value might lead to performance problems)
    # (defaults: 50 / 3000)
    pageSize:
        default: 50
        max: 3000

    # Context around match ("context" parameter)
    # (higher values might cause copyright issues and may stress the server)
    # Set to 0 to omit the left and right context altogether.
    # (defaults: 5 / 200)
    contextSize:
        default: 5
        max: 20
```

::: details Advanced parameters settings

You probably won't need to change these settings, but they are available for advanced users:

```yaml
parameters:
    # (...above settings...)

    # By default, should we include the grouped hits in
    # grouped responses? If false, just include group 
    # identity and size. Defaults to false. Can be overridden 
    # using the "includegroupcontents" URL parameter.
    # (default: false)
    writeHitsAndDocsInGroupedHits: false

    # If we're capturing part of our matches, should
    # we include empty captures? This can happen when the
    # clause to capture is optional, e.g. A:[]?
    # Defaults to false. Can be overridden using the 
    # "omitemptycaptures" URL parameter.
    # (default: false)
    omitEmptyCaptures: false
```

:::

### Protocol

These settings control how BlackLab Server responds to requests.

```yaml
# Settings related to BlackLab Server's protocol, i.e. requests and responses
protocol:

    # Value for the Access-Control-Allow-Origin HTTP header
    # See [CORS](https://developer.mozilla.org/en-US/docs/Web/HTTP/CORS) for more information.
    # (default: *, i.e. allow access from all origins)
    accessControlAllowOrigin: "*"

    # Default response type
    # (XML/JSON; default: XML)
    defaultOutputType: XML

    # If true, omits empty annotation values from XML results.
    # (default: false)
    omitEmptyProperties: false
```

### Authentication system

You can configure an authentication system in BlackLab. This does not take care of log in, sign up, etc., but only instructs BlackLab how to find the currently logged-in user (if there is one). This is useful if you want users to be able to create private corpora.

You first need to know how your authentication system (e.g. [Shibboleth](https://en.wikipedia.org/wiki/Shibboleth_(software))) can pass the logged-in user to applications. Systems can often be configured to use an HTTP header or a servlet request attribute. How your system passes the information to applications determines the type of configuration you need for BlackLab.

`authentication.system.class` specifies the class that implements the authentication system. The different classes get the userId from different sources. The main built-in systems are `AuthHttpBasic` (HTTP Basic authentication), `AuthRequestValue` (HTTP header, servlet attribute or request parameter) and `AuthDebugFixed` (fixed login for testing).

::: tip

BlackLab Frontend will need to be configured separately, although it uses similar settings. See [here](https://blacklab-frontend.ivdnt.org/configuration/global_settings.html) (look for e.g. `auth.source.type`, `auth.source.name`, etc.).

::: 

#### HTTP Basic authentication

To get the user id using HTTP Basic Authentication, you can use the `AuthHttpBasic` class.

Without any additional configuration, this will simply require that a user is logged in. You will have to ensure that the required HTTP header is set, e.g. by configuring Tomcat or a proxy server to check the user credentials.

Alternatively, you can specify a fixed user id and password in the configuration file. BlackLab will check the HTTP Basic Authentication header against these credentials, and if they match, the user will be logged in as the specified user id. This is mainly useful for testing purposes. Note that if no password is configured, any password is accepted!

By default, logging in is required for all requests. Set the `required` parameter to `false` to allow a client to search public corpora without logging in. This doesn't work with BlackLab Frontend, however.

```yaml
authentication:
    system:
        class: AuthHttpBasic
        userId: test@example.com
        password: secret123
```

#### HTTP header 

To read the user id from a HTTP request header `BlackLabUserId`:

```yaml
authentication:
    system:
        class: AuthRequestValue
        type: header
        # HTTP header name
        name: BlackLabUserId
```

Note that this can be unsafe because clients can send any HTTP header they want. You have to ensure that if a client sets this header, you don't just pass that to BlackLab but replace the client's value with the actual value from your authentication system.

#### Servlet request attribute

To read the user id from a servlet request attribute `userId`:

```yaml
authentication:
    system:
        class: AuthRequestValue
        type: attribute
        # name of the attribute that contains the user id
        name: userId
```

#### Request parameter (DEBUG)

To read the user id from a GET/POST parameter `user-id`:

```yaml
authentication:
    system:
        class: AuthRequestValue
        type: parameter
        # parameter name 
        name: user-id
```

Note that this is generally unsafe because clients have full control over request parameters. Only use this for internal testing.

#### Fixed login (DEBUG)

For testing, `AuthDebugFixed` can be useful. To set `me@example.com` as the fixed logged-in user:

```yaml
authentication:
    system:
        class: AuthDebugFixed
        userId: me@example.com
```

With this, BlackLab will simply accept that the specified user is always logged in. This is obviously not suitable to use in production.

To enable private user corpora, you also need to specify a `userIndexes` directory in which each user will get a subdirectory containing their corpora. See [User-managed corpora](/server/user-corpora) for more about this.


### Indexing

Indexing options. These apply to BlackLab Server only if private user corpora are enabled (i.e. if you have configured an [authentication](#authentication) system and `userIndexes` directory).

```yaml
# Options for indexing operations, if enabled
# (right now, in BLS, they're only enabled for logged-in users in
#  their own private area)
indexing:

    # Default number of threads to use for indexing operations
    # (more threads is faster, but uses more memory)
    # (default: 2)
    numberOfThreads: 6
    maxSumInputFileSizeMb: 2662

    # Max. number of corpora per user
    # (only relevant if you've configured private corpora and authentication)
    # (default: 10)
    maxNumberOfIndicesPerUser: 10

    # Max tokens for a private user index, default 100M
    userIndexMaxTokenCount: 100_000_000
```

(this section can also occur in `blacklab.yaml`, to apply to IndexTool; see [Configuring other tools](#configuring-other-tools))

For more about indexing, see [Indexing with BlackLab](/guide/index-your-data/create-an-index.md).

::: details Advanced indexing settings

You probably won't need to change these settings, but they are available for advanced users:

```yaml
indexing:
    # (...above settings...)

    # What to do if a document with the same persistent identifier
    # already exists in the index.
    # Options: fail (default), replace, skip
    # (note that this will never apply if no persistent identifier metadata field (role: pid) has been configured!)
    ifDocumentExists: fail
    
    # Should inline tags and relations be indexed case- and accent-sensitively?
    # This used to be the default, but we've switched over to case-insensitive
    # indexing by default. Set to true to revert to the old behavior.
    # (default: false)
    relationsSensitive: false

    # Max. length of a value of an annotation value (i.e. word, lemma)
    # or 0 for no limit (Lucene has a limit of 32766 characters for a term though;
    # longer values will cause an error)
    maxValueLength: 0

    # Are http downloads of e.g. metadata allowed?
    # (default: false)
    downloadAllowed: false

    # Where to cache downloaded files
    # (default: none)
    downloadCacheDir: /tmp/bls-download-cache

    # Max. size of entire download cache in MB
    # (default: 100)
    downloadCacheSizeMegs: 100

    # Max. size of single download in MB
    # (default: 100)
    downloadCacheMaxFileSizeMegs: 1

    # Max. number of zip files to keep opened
    # (useful if referring to external zip files containing metadata)
    # (default: 10)
    zipFilesMaxOpen: 10

    # Lucene indexing buffer size in MB. Larger values may improve indexing
    # throughput at the cost of additional heap usage.
    # (default: 512)
    ramBufferSizeMB: 512
```

:::

### Cache

BlackLab Server caches search results, so that if you run the same search again, it can return the results much faster.
Here you can configure the size of the cache, how long to keep results, etc.

You can try tweaking these settings depending on your server resources, corpus size and expected search volume. Be 
careful to leave enough memory for the operating system's disk cache, which can also help speed up searches. A general
rough guideline could be to try to keep half the system's memory available for the OS disk cache.

It is important to ensure that the JVM has the memory available to BlackLab Server that you want to use for caching. See [Memory usage](/server/#memory-usage).

With the default `BlsCache`, BlackLab checks heap pool usage after garbage collection approximately every
half second. If a supported heap pool is still at least 90% full, it evicts completed results and aborts
running searches; aborted searches remain subject to `denyAbortedSearchSec`. Queued searches are left
for a later cleanup. Until a later collection shows recovery, at most one queued search runs at a time,
so that progress remains possible even if no further collection occurs. This is a best-effort safeguard,
not a guarantee against out-of-memory errors:
rapid allocations can exhaust the heap before the check runs, and some JVMs or garbage collectors may
not expose the necessary pool information. It does not apply when the cache is disabled or another cache
implementation is used.

```yaml
#  Settings for job caching.
cache:

    # How much free memory the cache should shoot for (in megabytes) while cleaning up.
    # Because we don't have direct control over the garbage collector, we can't reliably clean up until
    # this exact number is available. Instead we just get rid of a few cached tasks whenever a
    # new task is added and we're under this target number.
    targetFreeMemMegs: 100

    # The minimum amount of free memory required to start a new search task. If this memory is not available,
    # your search will be queued.
    minFreeMemForSearchMegs: 50
    
    # Maximum number of searches that may be queued. If you try to add another search, this will return an error.
    # Queued searches don't take up memory, but it's no use building up a huge queue that will take a very long time
    # to get through. Better to ask users to return when server load is lower.
    maxQueuedSearches: 20,

    # How long after it was last accessed will a completed search task be removed from 
    # the cache? (in seconds)
    # (don't set this too low; instead, set targetFreeMemMegs, the target amount of free memory)
    # If you want to disable the cache altogether, set this to 0.
    maxJobAgeSec: 3600

    # After how much time should a running search be aborted?
    # (larger values put stress on the server, but allow complicated searches to complete)
    maxSearchTimeSec: 300

    # How long the client may keep results we give them in their local (browser) cache.
    # This is used to write HTTP cache headers. Low values mean clients might re-request
    # the same information, making clients less responsive and consuming more network resources.
    # Higher values make clients more responsive but could cause problems if the data (or worse,
    # the protocol) changes after an update. A value of an hour or so seems reasonable.
    clientCacheTimeSec: 3600
```

::: details Advanced cache settings

You probably won't need to change these settings, but they are available for advanced users:

```yaml
cache:
    # (...above settings...)

    # If a search is aborted, how long should we keep the search in the cache to prevent
    # the client from resubmitting right away? A sort of "deny list" if you will.
    denyAbortedSearchSec: 600
    
    # Maximum number of cache entries to keep.
    # BlsCache evicts the least worthy completed entries during cleanup.
    # Running and queued searches are not evicted to meet this limit.
    # Aborted searches are also kept for their configured cooldown.
    # Set to -1 for no entry limit, or 0 to disable caching (BlsCache).
    # Please note that memory use per cache entry may vary wildly,
    # so you may prefer to use targetFreeMemMegs to set a "free memory goal"
    # and/or maxJobAgeSec to set a maximum age for cache entries.
    maxNumberOfJobs: 100
    
    # The cache implementation to use.
    # (fully-qualified class name or simple class name (if in package nl.inl.blacklab.server.search) 
    # of SearchCache subclass to instantiate)
    # The default is BlsCache. An alternative is SimpleFastPerRequestCache, which is more
    # efficient if you have a large number of small corpora with a relatively high query frequency.
    implementation: BlsCache
```

:::

### Performance

Advanced settings related to tuning server load and client responsiveness.

Only experiment with these settings if you run into performance issues or if you want to optimize your server for a specific use case.

```yaml
performance:

    # How many search tasks should be able to run simultaneously
    # (set this to take advantage of the cores/threads available to the machine;
    # probably don't set it any larger, as this won't help and might hurt)
    # Note that this is a rough guideline, not an absolute maximum number of threads
    # that will ever be running. New searches are only started (unqueued) if there's 
    # fewer than this number of threads running.
    # Don't set this lower than 4, as BlackLab executes parts of a search in separate
    # threads, so a single search often needs multiple threads.
    # Setting this to -1 will try to determine the optimal number of threads to
    # use: one less than the number of CPU cores, with a minimum of 4.
    # (default: -1, automatic)
    maxConcurrentSearches: 6

    # How many threads may a single search task use at most?
    # (lower values will allow more simultaneous searches to run;
    # higher values improve search performance, but will crowd out other searches.
    # e.g. if you set this to the same number as maxConcurrentSearches, a single 
    # search may queue all other searches until it's done)
    # Setting this to -1 will calculate the optimal number of threads to use:
    # The highest number that's no more than maxConcurrentSearches and no more 
    # than 6, but at least 2.
    # (default: -1, automatic)
    maxThreadsPerSearch: 3

    # Abhort a count if the client hasn't asked about it for 30s
    # (lower values are easier on the server, but might abort a count too soon)
    abandonedCountAbortTimeSec: 30
```

### Plugins

Plugins allow you to customize BlackLab in several ways, such as adding query functions or converting files before 
indexing. You can configure a plugin using a separate configuration file or alternatively in the main configuration file.

::: tip per-plugin configuration files
Prefer placing a separate configuration file per plugin in the plugins directory. See [plugins](/development/customization/).
:::

Example of plugin configuration in the main configuration file (`blacklab-server.yaml` or `blacklab.yaml`):

```yaml
plugins:

    # Should we prepare plugins when they are first used?
    # (prepare() can take a while; during development, delayed preparation is
    # often convenient, but during production, you usually want to prepare right away)
    # Metadata is still initialized when listing plugins.
    # (default: false)
    delayInitialization: false

    # Allow these plugin ids to be used from BlackLab Server.
    # CAUTION: use at your own risk!
    allowed:
        - my-new-plugin
        - another-great-plugin

    plugins:
        my-new-plugin:
            # Configuration for my-new-plugin
            # (but prefer placing this in e.g.
            #  $BLACKLAB_CONFIG_DIR/plugins/my-new-plugin.yaml instead)
            dataFile: some-data-file.tsv
```

(place in `blacklab.yaml` to apply to e.g. IndexTool; see [Configuring other tools](#configuring-other-tools))

### Debug

These settings determine who can see debug information, and if and how metrics are collected.

```yaml
# Settings for diagnosing problems
debug:
    #  A list of IPs that will run in debug mode.
    #  In debug mode, ...
    #  - the /cache-info resource show the contents of the job cache
    #    (other debug information resources may be added in the future)
    #  - output is prettyprinted by default (can be overriden with the prettyprint
    #    GET parameter)
    # (Default: "127.0.0.1", "0:0:0:0:0:0:0:1", "::1")
    addresses:
    - 127.0.0.1       #  IPv4 localhost
    - 0:0:0:0:0:0:0:1 #  IPv6 localhost

    # Ignore the debug IP list and always allow debug info?
    # (default: false)
    alwaysAllowDebugInfo: false

    # For advanced monitoring. See https://github.com/instituutnederlandsetaal/BlackLab/tree/dev/instrumentation
    metricsProvider: ''
    requestInstrumentationProvider: ''
```

### Log

Settings related to logging. Currently only used for debugging purposes, but may be useful if you want to see what BlackLab Server is doing internally.

```yaml
# Settings related to logging
log:

    # What subjects to log messages for
    # (all default to false)
    trace:
        # BL trace settings
        indexOpening: false
        optimization: true
        queryExecution: true

        # BLS trace settings
        cache: true
```

(this section can also occur in `blacklab.yaml`, to apply to Query-/IndexTool; see [Configuring other tools](#configuring-other-tools))

## Configuring other tools

`blacklab-server.yaml` is a specific configuration file for BlackLab Server. In some (fairly rare) situations, you may want to configure other BlackLab tools such as QueryTool and IndexTool. For this, you can create a file called `blacklab.yaml` in one of the locations mentioned above.

The `log`, `search`, `indexing` and `plugins` sections can occur in `blacklab.yaml`. The other sections are specific to BlackLab Server and should not be in `blacklab.yaml`.

If you're not sure, you probably don't need `blacklab.yaml`.

**NOTE:** if it exists, BlackLab Server will read `blacklab.yaml` first, and only then read `blacklab-server.yaml`. So settings in the latter can override settings in the former.

## Configuration override files

<!-- @include: ../../_from_v5.md -->

You may choose to have both `blacklab-server.yaml` and `blacklab-server.override.yaml` files. As you might expect, settings in the second file override the ones in the first file. No "merging" is done; objects in the second file just overwrite whatever object was there previously.

This may be useful if you run BlackLab using Docker, e.g. to keep a mostly generic `blacklab-server.yaml` inside the container, and bind mount `blacklab-server.override.yaml` with your customizations.

This override mechanism also works with `blacklab.yaml`.
