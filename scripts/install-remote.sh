#!/bin/bash
# install-remote.sh - Install DBear on a remote server
#
# Usage:
#   ./scripts/install-remote.sh user@host
#   ./scripts/install-remote.sh user@host --with-plugins
#   ./scripts/install-remote.sh user@host --build-first
#
# This script copies the pre-built dbear-core binary and dbear-jdbc.jar
# to the remote server's ~/.dbear directory.
#
# Prerequisites:
#   - SSH access to the remote host
#   - Java 21+ installed on remote host
#   - Local builds completed (cargo build --release, mvn package)

set -e

# Colors
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Script directory
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"

# Default paths
REMOTE_DBEAR_PATH="~/.dbear"
SSH_PORT=22
IDENTITY_FILE=""
WITH_PLUGINS=false
BUILD_FIRST=false

# Usage
usage() {
    echo "Usage: $0 [OPTIONS] user@host"
    echo ""
    echo "Install DBear on a remote server via SSH."
    echo ""
    echo "Options:"
    echo "  -p, --port PORT       SSH port (default: 22)"
    echo "  -i, --identity FILE   SSH identity file"
    echo "  -d, --dest PATH       Remote installation path (default: ~/.dbear)"
    echo "  --with-plugins        Also install database plugins"
    echo "  --build-first         Build locally before installing"
    echo "  -h, --help            Show this help"
    echo ""
    echo "Examples:"
    echo "  $0 user@dbserver.example.com"
    echo "  $0 -p 2222 user@host --with-plugins"
    echo "  $0 --build-first user@host"
}

# Parse arguments
while [[ $# -gt 0 ]]; do
    case $1 in
        -p|--port)
            SSH_PORT="$2"
            shift 2
            ;;
        -i|--identity)
            IDENTITY_FILE="$2"
            shift 2
            ;;
        -d|--dest)
            REMOTE_DBEAR_PATH="$2"
            shift 2
            ;;
        --with-plugins)
            WITH_PLUGINS=true
            shift
            ;;
        --build-first)
            BUILD_FIRST=true
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        -*)
            echo -e "${RED}Unknown option: $1${NC}"
            usage
            exit 1
            ;;
        *)
            REMOTE_HOST="$1"
            shift
            ;;
    esac
done

# Validate host
if [[ -z "$REMOTE_HOST" ]]; then
    echo -e "${RED}Error: Remote host not specified${NC}"
    usage
    exit 1
fi

# Build SSH options
SSH_OPTS="-o BatchMode=yes -o StrictHostKeyChecking=accept-new"
if [[ "$SSH_PORT" != "22" ]]; then
    SSH_OPTS="$SSH_OPTS -p $SSH_PORT"
fi
if [[ -n "$IDENTITY_FILE" ]]; then
    SSH_OPTS="$SSH_OPTS -i $IDENTITY_FILE"
fi

# Build SCP options
SCP_OPTS=""
if [[ "$SSH_PORT" != "22" ]]; then
    SCP_OPTS="$SCP_OPTS -P $SSH_PORT"
fi
if [[ -n "$IDENTITY_FILE" ]]; then
    SCP_OPTS="$SCP_OPTS -i $IDENTITY_FILE"
fi

echo -e "${BLUE}========================================${NC}"
echo -e "${BLUE}  DBear Remote Installation${NC}"
echo -e "${BLUE}========================================${NC}"
echo ""
echo -e "Target host: ${GREEN}$REMOTE_HOST${NC}"
echo -e "Remote path: ${GREEN}$REMOTE_DBEAR_PATH${NC}"
echo ""

# Build first if requested
if $BUILD_FIRST; then
    echo -e "${YELLOW}Building DBear locally...${NC}"
    
    echo -e "  Building Rust core..."
    (cd "$PROJECT_ROOT/dbear-core" && cargo build --release) || {
        echo -e "${RED}Failed to build dbear-core${NC}"
        exit 1
    }
    
    echo -e "  Installing plugin parent POM & API..."
    (cd "$PROJECT_ROOT/dbear-plugins" && mvn install -N -DskipTests -q && mvn install -pl dbear-plugin-api -DskipTests -q) || {
        echo -e "${RED}Failed to install dbear-plugin-api${NC}"
        exit 1
    }

    echo -e "  Building Java bridge..."
    (cd "$PROJECT_ROOT/dbear-jdbc" && mvn package -DskipTests -q) || {
        echo -e "${RED}Failed to build dbear-jdbc${NC}"
        exit 1
    }
    
    if $WITH_PLUGINS; then
        echo -e "  Building plugins..."
        (cd "$PROJECT_ROOT/dbear-plugins" && mvn package -DskipTests -q) || {
            echo -e "${RED}Failed to build plugins${NC}"
            exit 1
        }
    fi
    
    echo -e "${GREEN}Build complete!${NC}"
    echo ""
fi

# Check local files exist
CORE_BINARY="$PROJECT_ROOT/dbear-core/target/release/dbear"
if [ ! -f "$CORE_BINARY" ]; then
    CORE_BINARY="$PROJECT_ROOT/dbear-core/target/release/dbear-core"
fi
JDBC_JAR="$PROJECT_ROOT/dbear-jdbc/target/dbear-jdbc-0.3.1.jar"

if [[ ! -f "$CORE_BINARY" ]]; then
    echo -e "${RED}Error: dbear-core binary not found at $CORE_BINARY${NC}"
    echo -e "Run: cd dbear-core && cargo build --release"
    exit 1
fi

if [[ ! -f "$JDBC_JAR" ]]; then
    echo -e "${RED}Error: dbear-jdbc.jar not found at $JDBC_JAR${NC}"
    echo -e "Run: cd dbear-jdbc && mvn package -DskipTests"
    exit 1
fi

# Test SSH connection
echo -e "${YELLOW}Testing SSH connection...${NC}"
if ! ssh $SSH_OPTS "$REMOTE_HOST" "echo 'SSH OK'" 2>/dev/null; then
    echo -e "${RED}Failed to connect to $REMOTE_HOST${NC}"
    echo -e "Check your SSH configuration and try again."
    exit 1
fi
echo -e "${GREEN}SSH connection OK${NC}"

# Check Java on remote
echo -e "${YELLOW}Checking Java on remote host...${NC}"
JAVA_VERSION=$(ssh $SSH_OPTS "$REMOTE_HOST" "java -version 2>&1 | head -1" 2>/dev/null || echo "not found")
if [[ "$JAVA_VERSION" == "not found" ]]; then
    echo -e "${RED}Java not found on remote host${NC}"
    echo -e "Please install Java 21+ on $REMOTE_HOST"
    exit 1
fi
echo -e "${GREEN}Found: $JAVA_VERSION${NC}"

# Create remote directories
echo -e "${YELLOW}Creating remote directories...${NC}"
ssh $SSH_OPTS "$REMOTE_HOST" "mkdir -p $REMOTE_DBEAR_PATH/{bin,lib,plugins,drivers}"
echo -e "${GREEN}Directories created${NC}"

# Copy dbear binary (and keep bin/dbear-core symlink for legacy callers)
echo -e "${YELLOW}Copying dbear binary...${NC}"
scp $SCP_OPTS "$CORE_BINARY" "$REMOTE_HOST:$REMOTE_DBEAR_PATH/bin/dbear"
ssh $SSH_OPTS "$REMOTE_HOST" "chmod +x $REMOTE_DBEAR_PATH/bin/dbear && ln -sf dbear $REMOTE_DBEAR_PATH/bin/dbear-core"
echo -e "${GREEN}dbear installed${NC}"

# Copy dbear-jdbc.jar
echo -e "${YELLOW}Copying dbear-jdbc.jar...${NC}"
scp $SCP_OPTS "$JDBC_JAR" "$REMOTE_HOST:$REMOTE_DBEAR_PATH/lib/dbear-jdbc.jar"
echo -e "${GREEN}dbear-jdbc.jar installed${NC}"

# Copy plugins if requested
if $WITH_PLUGINS; then
    echo -e "${YELLOW}Copying plugins...${NC}"
    PLUGIN_COUNT=0
    for plugin_jar in "$PROJECT_ROOT"/dbear-plugins/*/target/dbear-*.jar; do
        if [[ -f "$plugin_jar" ]] && [[ "$plugin_jar" != *-sources.jar ]] && [[ "$plugin_jar" != *-javadoc.jar ]]; then
            jar_name=$(basename "$plugin_jar")
            if [[ "$jar_name" == dbear-plugin-api-*.jar ]]; then
                continue
            fi
            scp $SCP_OPTS "$plugin_jar" "$REMOTE_HOST:$REMOTE_DBEAR_PATH/plugins/$jar_name"
            PLUGIN_COUNT=$((PLUGIN_COUNT + 1))
        fi
    done
    echo -e "${GREEN}$PLUGIN_COUNT plugins installed${NC}"
fi

# Verify installation
echo ""
echo -e "${YELLOW}Verifying installation...${NC}"
ssh $SSH_OPTS "$REMOTE_HOST" "
    echo 'Installation at $REMOTE_DBEAR_PATH:'
    echo '  bin/dbear-core:' \$(test -x $REMOTE_DBEAR_PATH/bin/dbear-core && echo 'OK' || echo 'MISSING')
    echo '  lib/dbear-jdbc.jar:' \$(test -f $REMOTE_DBEAR_PATH/lib/dbear-jdbc.jar && echo 'OK' || echo 'MISSING')
    echo '  plugins:' \$(ls $REMOTE_DBEAR_PATH/plugins/*.jar 2>/dev/null | wc -l) 'files'
    echo '  drivers:' \$(ls $REMOTE_DBEAR_PATH/drivers/*.jar 2>/dev/null | wc -l) 'files'
"

echo ""
echo -e "${GREEN}========================================${NC}"
echo -e "${GREEN}  Installation Complete!${NC}"
echo -e "${GREEN}========================================${NC}"
echo ""
echo -e "To use DBear remotely from Emacs:"
echo ""
echo -e "  ${BLUE}(require 'dbear-remote)${NC}"
echo -e "  ${BLUE}(setq dbear-remote-host \"$REMOTE_HOST\")${NC}"
echo -e "  ${BLUE}(dbear)${NC}"
echo ""
echo -e "Or for TRAMP auto-detection:"
echo ""
echo -e "  ${BLUE}(setq dbear-remote-auto-detect-tramp t)${NC}"
echo -e "  ;; Then open a file via TRAMP: /ssh:$REMOTE_HOST:/path/to/file"
echo -e "  ;; DBear will automatically use the remote host"
echo ""
