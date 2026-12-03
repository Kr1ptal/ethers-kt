# logger

Inline logging extensions over [kotlin-logging](https://github.com/oshai/kotlin-logging) (package
`io.ethers.logger`), used internally by `ethers-providers`, `ethers-rpc` and `ethers-ens`. It is an `implementation`
dependency of those modules, so it is not on your compile classpath; configure logging through your own
kotlin-logging / SLF4J backend. Targets JVM, Android, macOS and iOS.

## Features

- **Lazy log messages**: `KLogger` extensions `trc`, `dbg`, `inf`, `wrn`, `err` check whether the level is enabled
  before building the message, so disabled levels cost nothing. `dbg`, `inf` and `err` have an overload taking a
  `Throwable`.
- **Logger lookup**: `getLogger()` returns a `KLogger` named after the enclosing class or file.
- **JVM runtime backend**: the JVM target declares Log4j 2 (`log4j-core`, `log4j-api`, `log4j-slf4j2-impl`) as a
  runtime dependency. The module's `log4j2.xml` is excluded from the published jar, so the configuration is yours.
  Android has no bundled backend.

## 💻 Example

```kotlin
private val LOG = getLogger()

LOG.trc { "trace message" }
LOG.dbg { "debug message" }
LOG.inf { "info message" }
LOG.wrn { "warn message" }
LOG.err { "error message" }
LOG.err(Exception("thrown exception message")) { "error message with thrown exception" }
```

## More

- Modules that log through it: [ethers-providers](../ethers-providers/README.md)
