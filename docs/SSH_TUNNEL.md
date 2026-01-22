# DBear SSH Tunnel (Jump Server) Support

## Overview

SSH Tunnel support allows connecting to databases that are not directly accessible from the client machine. This is common in production environments where databases are behind firewalls or in private networks.

## Connection Scenarios

### 1. Direct Connection
```
Client → Database
```

### 2. SSH Tunnel (Local Port Forwarding)
```
Client → SSH Server (Jump Host) → Database
        [localhost:localPort]    [dbHost:dbPort]
```

### 3. SSH Tunnel with Bastion Host
```
Client → Bastion Host → Internal SSH → Database
        [Jump Server 1]  [Jump Server 2]
```

## Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                         Emacs (dbear.el)                        │
│  ┌─────────────────────────────────────────────────────────┐    │
│  │              Connection Configuration                    │    │
│  │  - SSH Host, Port, User, Auth (password/key)            │    │
│  │  - Database Host, Port (as seen from SSH server)        │    │
│  └─────────────────────────────────────────────────────────┘    │
└────────────────────────────┬────────────────────────────────────┘
                             │ msgpack
┌────────────────────────────┼────────────────────────────────────┐
│                    Rust Core (dbear-core)                       │
│  ┌─────────────────────────────────────────────────────────┐    │
│  │              SSH Tunnel Manager                          │    │
│  │  - Manages tunnel lifecycle                              │    │
│  │  - Maps connection_id → tunnel                           │    │
│  │  - Handles reconnection                                  │    │
│  └─────────────────────────────────────────────────────────┘    │
└────────────────────────────┬────────────────────────────────────┘
                             │ Thrift IPC
┌────────────────────────────┼────────────────────────────────────┐
│                    Java Bridge (dbear-jdbc)                     │
│  ┌─────────────────────────────────────────────────────────┐    │
│  │              SSH Tunnel Service (JSch)                   │    │
│  │  - Creates SSH sessions                                  │    │
│  │  - Sets up local port forwarding                         │    │
│  │  - Manages tunnel connections                            │    │
│  └─────────────────────────────────────────────────────────┘    │
│                             │                                    │
│  ┌─────────────────────────────────────────────────────────┐    │
│  │              JDBC Connection                             │    │
│  │  - Connects to localhost:localPort                       │    │
│  │  - Traffic forwarded through SSH tunnel                  │    │
│  └─────────────────────────────────────────────────────────┘    │
└─────────────────────────────────────────────────────────────────┘
                             │
                             │ SSH Tunnel
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│                      SSH Server (Jump Host)                     │
│                             │                                    │
│                             │ Internal Network                   │
│                             ▼                                    │
│  ┌─────────────────────────────────────────────────────────┐    │
│  │                    Database Server                       │    │
│  │                    (dbHost:dbPort)                       │    │
│  └─────────────────────────────────────────────────────────┘    │
└─────────────────────────────────────────────────────────────────┘
```

## Configuration

### SSH Tunnel Settings

```elisp
;; Emacs configuration structure
(defclass dbear-ssh-config ()
  ((enabled :initarg :enabled
            :type boolean
            :initform nil)
   (host :initarg :host
         :type string
         :documentation "SSH server hostname")
   (port :initarg :port
         :type integer
         :initform 22)
   (user :initarg :user
         :type string)
   (auth-type :initarg :auth-type
              :type symbol
              :initform 'password
              :documentation "'password, 'public-key, 'agent")
   (password :initarg :password
             :type (or null string)
             :initform nil)
   (private-key-path :initarg :private-key-path
                     :type (or null string)
                     :initform nil)
   (passphrase :initarg :passphrase
               :type (or null string)
               :initform nil)
   (local-port :initarg :local-port
               :type (or null integer)
               :initform nil
               :documentation "Local port for forwarding (auto-assigned if nil)")
   (keep-alive-interval :initarg :keep-alive-interval
                        :type integer
                        :initform 30
                        :documentation "SSH keep-alive interval in seconds")
   (connection-timeout :initarg :connection-timeout
                       :type integer
                       :initform 30000
                       :documentation "Connection timeout in milliseconds")))
```

### Connection with SSH Tunnel

```elisp
;; Example: Connect to PostgreSQL via SSH tunnel
(dbear-connect
 :name "Production DB"
 :driver "postgresql"
 :host "db.internal.example.com"  ; Host as seen from SSH server
 :port 5432
 :database "myapp"
 :user "dbuser"
 :password "dbpass"
 :ssh (make-instance 'dbear-ssh-config
        :enabled t
        :host "bastion.example.com"
        :port 22
        :user "admin"
        :auth-type 'public-key
        :private-key-path "~/.ssh/id_rsa"))
```

## Implementation

### Thrift Schema

```thrift
struct SshConfig {
    1: required bool enabled,
    2: required string host,
    3: required i32 port,
    4: required string user,
    5: required string authType,  // "password", "publicKey", "agent"
    6: optional string password,
    7: optional string privateKeyPath,
    8: optional string passphrase,
    9: optional i32 localPort,
    10: optional i32 keepAliveInterval,
    11: optional i32 connectionTimeout
}

struct ConnectRequest {
    1: required string connectionId,
    2: required string driver,
    3: required string url,
    4: optional string user,
    5: optional string password,
    6: optional map<string, string> properties,
    7: optional SshConfig sshConfig  // NEW: SSH tunnel configuration
}
```

### Java Implementation (JSch)

```java
// SshTunnelManager.java
public class SshTunnelManager {
    private final Map<String, SshTunnel> tunnels = new ConcurrentHashMap<>();
    
    public SshTunnel createTunnel(String connectionId, SshConfig config, 
                                   String remoteHost, int remotePort) throws JSchException {
        JSch jsch = new JSch();
        
        // Configure authentication
        switch (config.getAuthType()) {
            case "publicKey":
                if (config.getPassphrase() != null) {
                    jsch.addIdentity(config.getPrivateKeyPath(), config.getPassphrase());
                } else {
                    jsch.addIdentity(config.getPrivateKeyPath());
                }
                break;
            case "agent":
                // Use SSH agent
                IdentityRepository repo = new AgentIdentityRepository(new SSHAgentConnector());
                jsch.setIdentityRepository(repo);
                break;
        }
        
        Session session = jsch.getSession(config.getUser(), config.getHost(), config.getPort());
        
        if ("password".equals(config.getAuthType())) {
            session.setPassword(config.getPassword());
        }
        
        // Disable strict host key checking (or use known_hosts)
        session.setConfig("StrictHostKeyChecking", "no");
        session.setServerAliveInterval(config.getKeepAliveInterval() * 1000);
        session.connect(config.getConnectionTimeout());
        
        // Set up local port forwarding
        int localPort = config.getLocalPort() != null ? config.getLocalPort() : 0;
        int assignedPort = session.setPortForwardingL(localPort, remoteHost, remotePort);
        
        SshTunnel tunnel = new SshTunnel(session, assignedPort, remoteHost, remotePort);
        tunnels.put(connectionId, tunnel);
        
        return tunnel;
    }
    
    public void closeTunnel(String connectionId) {
        SshTunnel tunnel = tunnels.remove(connectionId);
        if (tunnel != null) {
            tunnel.close();
        }
    }
    
    public int getLocalPort(String connectionId) {
        SshTunnel tunnel = tunnels.get(connectionId);
        return tunnel != null ? tunnel.getLocalPort() : -1;
    }
}

public class SshTunnel implements AutoCloseable {
    private final Session session;
    private final int localPort;
    private final String remoteHost;
    private final int remotePort;
    
    // ... constructor, getters
    
    @Override
    public void close() {
        if (session != null && session.isConnected()) {
            session.disconnect();
        }
    }
    
    public boolean isConnected() {
        return session != null && session.isConnected();
    }
}
```

### Connection Flow with SSH Tunnel

```java
// In ThriftRequestHandler.handleConnect()
public ConnectionInfo handleConnect(ConnectRequest request) throws Exception {
    String connectionId = request.getConnectionId();
    SshConfig sshConfig = request.getSshConfig();
    
    String effectiveHost;
    int effectivePort;
    
    if (sshConfig != null && sshConfig.isEnabled()) {
        // Extract remote host/port from JDBC URL
        String remoteHost = extractHostFromUrl(request.getUrl());
        int remotePort = extractPortFromUrl(request.getUrl());
        
        // Create SSH tunnel
        SshTunnel tunnel = sshTunnelManager.createTunnel(
            connectionId, sshConfig, remoteHost, remotePort);
        
        // Connect via localhost through tunnel
        effectiveHost = "127.0.0.1";
        effectivePort = tunnel.getLocalPort();
        
        // Modify JDBC URL to use tunnel
        String tunnelUrl = replaceHostPort(request.getUrl(), effectiveHost, effectivePort);
        
        // Connect to database through tunnel
        connectionRegistry.connectWithUrl(connectionId, request.getDriver(), 
            tunnelUrl, effectiveHost, effectivePort, ...);
    } else {
        // Direct connection
        connectionRegistry.connectWithUrl(connectionId, request.getDriver(),
            request.getUrl(), ...);
    }
    
    return toThriftConnectionInfo(connectionRegistry.getConnectionInfo(connectionId));
}
```

## Maven Dependencies

```xml
<!-- pom.xml -->
<dependency>
    <groupId>com.jcraft</groupId>
    <artifactId>jsch</artifactId>
    <version>0.1.55</version>
</dependency>

<!-- Alternative: Apache MINA SSHD (more modern) -->
<dependency>
    <groupId>org.apache.sshd</groupId>
    <artifactId>sshd-core</artifactId>
    <version>2.11.0</version>
</dependency>
```

## Security Considerations

### 1. Credential Storage
- SSH passwords and passphrases should be encrypted at rest
- Use DBear's existing AES-256-GCM encryption for sensitive data
- Support SSH agent for key management

### 2. Host Key Verification
- Option to use `~/.ssh/known_hosts`
- Option to prompt user for unknown hosts
- Option to disable verification (not recommended for production)

### 3. Key File Permissions
- Validate private key file permissions (should be 600)
- Warn user if permissions are too open

### 4. Connection Timeout
- Implement proper timeout handling
- Auto-reconnect on tunnel failure
- Graceful degradation

## User Interface

### Connection Wizard (transient.el)

```
┌─────────────────────────────────────────────────────────┐
│              New Database Connection                     │
├─────────────────────────────────────────────────────────┤
│ Connection Name: [Production DB                    ]    │
│ Driver:          [PostgreSQL                    ▼]      │
│                                                         │
│ ─── Database ───────────────────────────────────────    │
│ Host:     [db.internal.example.com              ]       │
│ Port:     [5432    ]                                    │
│ Database: [myapp                                ]       │
│ User:     [dbuser                               ]       │
│ Password: [********                             ]       │
│                                                         │
│ ─── SSH Tunnel ─────────────────────────────────────    │
│ [x] Use SSH Tunnel                                      │
│ SSH Host:     [bastion.example.com              ]       │
│ SSH Port:     [22      ]                                │
│ SSH User:     [admin                            ]       │
│ Auth Type:    ( ) Password  (•) Private Key  ( ) Agent  │
│ Key File:     [~/.ssh/id_rsa                    ] [...]  │
│ Passphrase:   [                                 ]       │
│                                                         │
│ [Test Connection]              [Cancel]  [Connect]      │
└─────────────────────────────────────────────────────────┘
```

## Error Handling

| Error | Cause | Resolution |
|-------|-------|------------|
| `Auth fail` | Wrong password/key | Check credentials |
| `Connection refused` | SSH server not running | Verify SSH server |
| `Host key verification failed` | Unknown host | Add to known_hosts |
| `Permission denied (publickey)` | Key not accepted | Check key permissions |
| `Channel open failure` | Port forwarding denied | Check SSH server config |
| `Connection timed out` | Network issue | Check firewall rules |

## Testing

### Unit Tests
- Mock JSch session for tunnel creation
- Test URL rewriting for tunnel
- Test tunnel lifecycle management

### Integration Tests
- Test with local SSH server (Docker)
- Test reconnection on tunnel failure
- Test multiple concurrent tunnels

## References

- [JSch Documentation](http://www.jcraft.com/jsch/)
- [Apache MINA SSHD](https://mina.apache.org/sshd-project/)
- [SSH Port Forwarding](https://www.ssh.com/academy/ssh/tunneling/example)
- [DBeaver SSH Tunnel](https://dbeaver.com/docs/wiki/SSH-Tunnels/)
