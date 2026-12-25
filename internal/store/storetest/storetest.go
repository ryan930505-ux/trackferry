// Package storetest 为不测试迁移的用例提供独立的空库。
package storetest

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"sync"
	"testing"

	"trackferry/internal/store"
)

// 每个测试进程用当前迁移建一次空库，只保留关闭后的主文件内容。
var emptyDB = sync.OnceValues(func() ([]byte, error) {
	dir, err := os.MkdirTemp("", "trackferry-store-*")
	if err != nil {
		return nil, err
	}
	defer os.RemoveAll(dir)
	path := filepath.Join(dir, "empty.db")
	st, err := store.Open(context.Background(), path)
	if err != nil {
		return nil, err
	}
	if err := st.Close(); err != nil {
		return nil, err
	}
	// 最后一个连接关闭后，WAL 应已写回主文件。
	if info, err := os.Stat(path + "-wal"); err == nil {
		if info.Size() != 0 {
			return nil, errors.New("测试空库关闭后 WAL 仍有数据")
		}
	} else if !os.IsNotExist(err) {
		return nil, err
	}
	return os.ReadFile(path)
})

// Open 在本用例的临时目录中打开空库副本，测试结束时关闭。
func Open(t testing.TB, dir string) *store.Store {
	t.Helper()
	data, err := emptyDB()
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "t.db")
	if err := os.WriteFile(path, data, 0o600); err != nil {
		t.Fatal(err)
	}
	st, err := store.Open(t.Context(), path)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	return st
}
