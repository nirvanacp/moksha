package servelet

import (
	"database/sql"
	"fmt"
	"sync"
)

var (
	mu       sync.Mutex
	database *sql.DB
)

// DB returns the servelet's SQLite database. It has one connection, so a transaction holds it
// until Commit or Rollback; do not run queries outside the transaction meanwhile. Call DB each
// time instead of keeping the result: when a request ends with a transaction or rows still
// open, the host rolls the transaction back and the library replaces the pool, so the next
// request does not wait for a connection that never comes back.
func DB() *sql.DB {
	mu.Lock()
	defer mu.Unlock()
	if database == nil {
		db, err := sql.Open("let", "")
		if err != nil {
			panic(err)
		}
		db.SetMaxOpenConns(1)
		db.SetMaxIdleConns(1)
		database = db
	}
	return database
}

// releaseLeaked replaces the pool when a request left its connection in use.
func releaseLeaked() {
	mu.Lock()
	db := database
	if db == nil || db.Stats().InUse == 0 {
		mu.Unlock()
		return
	}
	database = nil
	mu.Unlock()
	_ = db.Close()
	hostLog(levelWarn, "a request left a transaction or rows open; the database connection was replaced")
}

// Migrate brings the schema up to date. steps[i] moves the schema from version i to i+1; the
// version is SQLite's user_version. Each pending step runs in its own transaction. Only append
// steps: never edit or remove one that has shipped.
func Migrate(steps ...string) error {
	db := DB()
	var version int
	if err := db.QueryRow("PRAGMA user_version").Scan(&version); err != nil {
		return fmt.Errorf("read schema version: %w", err)
	}
	if version > len(steps) {
		return fmt.Errorf("the database is at schema version %d, newer than the %d steps of this servelet", version, len(steps))
	}
	for i := version; i < len(steps); i++ {
		tx, err := db.Begin()
		if err != nil {
			return err
		}
		if _, err := tx.Exec(steps[i]); err != nil {
			_ = tx.Rollback()
			return fmt.Errorf("schema step %d: %w", i+1, err)
		}
		if _, err := tx.Exec(fmt.Sprintf("PRAGMA user_version = %d", i+1)); err != nil {
			_ = tx.Rollback()
			return err
		}
		if err := tx.Commit(); err != nil {
			return err
		}
	}
	return nil
}
