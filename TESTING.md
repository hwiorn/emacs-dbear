# DBear Testing Guide

## Automated Tests

### Core Module Tests

```bash
# Test core modules loading
cd /Users/gglee/emacs-dbear
emacs --batch -L lisp \
  --eval "(require 'dbear-faces)" \
  --eval "(require 'dbear-core)" \
  --eval "(require 'dbear-eieio)" \
  --eval "(message \"Core modules loaded successfully\")"
```

**Expected output**: `Core modules loaded successfully`

### Entity Model Tests

```bash
# Test entity creation and navigation
emacs --batch -L lisp \
  --eval "(require 'dbear-eieio)" \
  --eval "
(let ((conn (dbear-make-connection \"test\" :name \"Test\" :driver \"postgresql\")))
  (let ((db (dbear-make-database \"mydb\" conn)))
    (let ((schema (dbear-make-schema \"public\" db)))
      (let ((table (dbear-make-table \"users\" schema)))
        (message \"Full name: %s\" (dbear-entity-full-name table))
        (message \"Connection: %s\" (dbear-entity-name (dbear-entity-connection table)))))))"
```

**Expected output**: 
```
Full name: Test.mydb.public.users
Connection: Test
```

## Manual Tests

### 1. Home Screen Test

**Prerequisites**: Emacs with `magit-section` installed

**Steps**:
1. Start Emacs: `emacs -L lisp -l dbear.el`
2. Run: `M-x dbear`
3. Verify:
   - [ ] Logo displays (GUI: image, Terminal: ASCII art)
   - [ ] Version header shows
   - [ ] "Active Connections" section appears
   - [ ] Command hints at bottom
   - [ ] Core status indicator shows

**Expected behavior**:
- GUI Emacs: Should show webp logo centered
- Terminal Emacs: Should show ASCII art logo
- Navigation keys (n/p/j/k) should work
- Help (?) should show help buffer

### 2. Connection Wizard Test

**Steps**:
1. From home screen, press `c` or `N`
2. Verify transient menu appears with:
   - [ ] PostgreSQL option (p)
   - [ ] MySQL option (m)
   - [ ] SQLite option (s)
3. Select PostgreSQL (p)
4. Verify connection form appears with fields:
   - [ ] Host
   - [ ] Port
   - [ ] Database
   - [ ] User
   - [ ] Password

### 3. Browser Navigation Test

**Prerequisites**: Active database connection

**Steps**:
1. From home screen, select connection and press `RET` or `o`
2. Verify browser opens with:
   - [ ] Connection info header
   - [ ] Database hierarchy (expandable sections)
   - [ ] Command hints at bottom
3. Navigate with `n/p` or `j/k`
4. Expand sections with `TAB`
5. Verify lazy loading:
   - [ ] "(loading...)" appears briefly
   - [ ] Children populate after load

### 4. Entity CRUD Test

**Prerequisites**: Active connection to test database

**Steps**:
1. Open browser for connection
2. Expand database → schema → tables
3. Select a table
4. Press `RET` to show data
5. Verify:
   - [ ] Query editor opens
   - [ ] SQL shows `SELECT * FROM ... LIMIT 100`
   - [ ] Query executes
   - [ ] Results display in vtable

### 5. SQL Editor Test

**Steps**:
1. From home screen or browser, press `s` or `c`
2. Verify SQL editor opens with:
   - [ ] SQL syntax highlighting
   - [ ] Connection info in header
   - [ ] Key bindings work (C-c C-c to execute)
3. Type a simple query: `SELECT 1;`
4. Press `C-c C-c`
5. Verify:
   - [ ] Query executes
   - [ ] Results appear
   - [ ] Execution time shown

## Integration Tests

### Full Navigation Flow

**Test the complete user journey**:

1. **Start**: `M-x dbear`
   - ✓ Home screen appears

2. **Connect**: Press `c` → Select PostgreSQL → Fill form → Connect
   - ✓ Connection appears in home screen

3. **Browse**: Select connection → Press `RET`
   - ✓ Browser opens
   - ✓ Databases load

4. **Explore**: Expand database → schema → tables
   - ✓ Lazy loading works
   - ✓ Tables appear

5. **View Data**: Select table → Press `RET`
   - ✓ SQL editor opens with SELECT query
   - ✓ Results display

6. **Query**: Press `c` from browser
   - ✓ New SQL editor opens
   - ✓ Can execute custom queries

7. **Return**: Press `q` to close buffers
   - ✓ Returns to previous buffer

## Known Issues

### Batch Mode Limitations

- `magit-section` not available in batch mode
- UI components cannot be tested in batch mode
- Manual testing required for:
  - Home screen rendering
  - Browser tree view
  - Section expansion/collapse

### Compile-time Warnings

The following warnings are harmless and can be ignored:

```
Warning: Optimization failure for cl-typep: Handler: cl-typep--inliner
(error "Unknown type dbear-connection")
```

These are EIEIO compile-time optimization warnings that don't affect runtime behavior.

## Test Checklist

### Core Functionality
- [x] Entity model creation
- [x] Entity navigation (parent/children)
- [x] Entity full name generation
- [x] Connection entity
- [x] Database entity
- [x] Schema entity
- [x] Table entity
- [x] Column entity

### UI Components
- [ ] Home screen logo (GUI)
- [ ] Home screen logo (Terminal)
- [ ] Connection list rendering
- [ ] Browser tree view
- [ ] Lazy loading indicators
- [ ] Section expand/collapse
- [ ] Key bindings

### Integration
- [ ] Home → Connection wizard
- [ ] Home → Browser
- [ ] Home → SQL editor
- [ ] Browser → SQL editor
- [ ] Browser → Table data
- [ ] Query execution
- [ ] Result display

## Next Steps

1. **Backend Integration**
   - Implement Rust IPC handlers for metadata
   - Test with real database connections
   - Verify async loading

2. **Performance Testing**
   - Test with large databases (1000+ tables)
   - Verify lazy loading performance
   - Check memory usage

3. **Error Handling**
   - Test connection failures
   - Test query errors
   - Verify error messages

4. **User Testing**
   - Get feedback on UI/UX
   - Test with different databases
   - Verify cross-platform compatibility
