<p align="center">
  <img src="assets/logo.webp" alt="DBear Logo" width="200"/>
</p>

<h1 align="center">DBear</h1>

<p align="center">
  <strong>A Modern Database Manager for Emacs</strong>
</p>

<p align="center">
  <em>Work in Progress</em>
</p>

---

## Overview

DBear (/diːˈbɛər/) is a modern database management tool for Emacs, inspired by DBeaver and emacs-edbi. It provides a powerful, extensible, and user-friendly interface for database operations within Emacs.

### Architecture

```
Emacs (dbear.el) <--msgpack--> dbear (Rust binary) <--Cap'n Proto--> Java Process (JDBC)
                                      |                              |
                                      +------ Arrow Flight ----------+
                                      (Large dataset transfer)
```

### Key Features (Planned)

- **Modern Emacs UI**: Uses vtable.el, magit-section, and transient.el
- **Multiple Database Support**: PostgreSQL, MySQL, SQLite, and more via JDBC
- **Lazy Loading**: Efficient handling of large datasets
- **Encrypted Configuration**: Secure storage of connection credentials using DuckDB + AES-256-GCM
- **Arrow Flight**: High-performance data transfer for large result sets
- **Tree View**: Hierarchical database browser
- **Connection Wizard**: Easy database connection setup

## Project Status

**Current Phase**: Foundation & Core Implementation

- ✅ Project structure and architecture design
- ✅ Rust core with msgpack communication
- ✅ Java JDBC bridge with Arrow Flight
- ✅ Emacs UI components (tree view, connection wizard, result display)
- ✅ Cap'n Proto IPC schema
- ✅ DuckDB configuration storage with encryption
- ⏳ Integration and testing
- ⏳ Documentation

## Building

### Prerequisites

- Emacs 29.1+
- Rust 1.70+
- Java 21+
- Maven 3.9+
- Cap'n Proto (optional, for schema compilation)

### Build Steps

```bash
# Build Rust core
cd dbear-core
cargo build --release

# Build Java bridge
cd ../dbear-jdbc
mvn package

# The binaries will be:
# - dbear-core/target/release/dbear
# - dbear-jdbc/target/dbear-jdbc-0.1.0-SNAPSHOT.jar
```

### Installing Cap'n Proto (Optional)

```bash
# Debian/Ubuntu
sudo apt install capnproto

# macOS
brew install capnp

# Arch Linux
sudo pacman -S capnproto
```

## Development

See [AGENTS.md](AGENTS.md) for detailed architecture documentation and development roadmap.

### Running Tests

```bash
# Emacs Lisp tests
emacs --batch -L lisp -l test/dbear-test.el -f ert-run-tests-batch-and-exit

# Rust tests
cd dbear-core && cargo test

# Java tests
cd dbear-jdbc && mvn test
```

## Project Structure

```
emacs-dbear/
├── AGENTS.md                    # Architecture & design document
├── README.md                    # This file
├── lisp/                        # Emacs Lisp files
│   ├── dbear.el                 # Main entry point
│   ├── dbear-tree.el            # Database tree view
│   ├── dbear-connect.el         # Connection wizard
│   ├── dbear-result.el          # Query results display
│   ├── dbear-query.el           # SQL query editor
│   └── dbear-eieio.el           # EIEIO class definitions
├── dbear-core/                  # Rust core
│   ├── Cargo.toml
│   ├── build.rs                 # Cap'n Proto code generation
│   ├── schemas/dbear.capnp      # IPC protocol schema
│   └── src/                     # Rust source files
├── dbear-jdbc/                  # Java JDBC bridge
│   ├── pom.xml
│   └── src/main/java/org/dbear/
├── test/                        # Tests
│   └── dbear-test.el            # ERT tests
└── references/                  # Reference implementations
    ├── emacs-edbi/              # edbi reference
    └── dbeaver/                 # DBeaver plugin reference
```

## License

GPL-3.0

## Acknowledgments

- Inspired by [DBeaver](https://dbeaver.io/) and [emacs-edbi](https://github.com/kiwanami/emacs-edbi)
- Uses [Apache Arrow](https://arrow.apache.org/) for efficient data transfer
- Built with [Rust](https://www.rust-lang.org/), [Java](https://openjdk.org/), and [Emacs Lisp](https://www.gnu.org/software/emacs/)

---

<p align="center">
  <strong>Stay tuned for updates!</strong>
</p>
