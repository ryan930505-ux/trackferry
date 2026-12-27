package library

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"maps"
	"slices"
	"strings"

	"trackferry/internal/store"
)

// Remote paths may span volumes, user homes and UNC shares. Derive each path
// independently so unrelated additions never change an existing folder ID.
// Keep server-relative paths. For an unknown absolute layout, hide the mount or home
// and the first folder under it, at a depth that does not depend on the file.
func remoteFolderPath(raw string) (root, rel string) {
	raw = strings.ReplaceAll(raw, "\\", "/")
	if strings.Contains(raw, "://") {
		return "", ""
	}
	dirs, file, ok := cleanFolderFilePath(raw)
	if !ok {
		return "", ""
	}
	drive := ""
	if len(raw) >= 2 && isASCIIAlpha(raw[0]) && raw[1] == ':' {
		drive = strings.ToLower(raw[:2])
	}
	if drive == "" && !strings.HasPrefix(raw, "/") {
		return "", strings.Join(append(dirs, file), "/")
	}
	floor := 0
	if strings.HasPrefix(raw, "//") {
		floor = 2
	}
	// A mount name, user home or drive is not an album. Do not
	// interpret a folder deeper in the collection named "Home" as a user.
	if len(dirs) > 0 && floor == 0 {
		first := strings.ToLower(dirs[0])
		switch first {
		case "users", "home", "homes", "mnt", "volumes":
			floor = 2
		default:
			if strings.HasPrefix(first, "vol") && len(first) > 3 && strings.Trim(first[3:], "0123456789") == "" {
				floor = 2
			}
		}
	}
	if floor < len(dirs) && strings.EqualFold(dirs[floor], "homes") {
		floor += 2
	}
	// Without a known music folder, the root is the first folder under the mount or home: a
	// fixed depth, never the file's own parent, so an album's songs and its CD1 subfolder
	// stay under one root.
	cut := min(len(dirs), floor+1)
findRoot:
	for i := floor; i < len(dirs); i++ {
		switch strings.ToLower(dirs[i]) {
		case "music", "音乐", "音乐库", "music library", "audiobooks", "books", "音乐文件夹":
			cut = i + 1
			break findRoot
		}
	}
	prefix := drive + "/" + strings.Join(dirs[:cut], "/")
	return rootSignature(prefix), strings.Join(append(dirs[cut:], file), "/")
}

// Stable per-source aliases keep equal album names on different mounts
// distinct. Persist only fingerprints, including when a mount goes offline.
func (l *Library) logicalPaths(ctx context.Context, rows []store.TrackRow, sourcePaths map[string]bool) (map[string]string, map[string]string, error) {
	const key = "library.folder_roots"
	var paths map[string]string
	settings := map[string]string{}
	var aliases map[string]map[string]int
	changed := false
	for _, t := range rows {
		if !t.Remote() {
			continue
		}
		src := l.sourceOf(t)
		if src == "" {
			continue
		}
		if _, seen := sourcePaths[src]; !seen {
			sourcePaths[src] = false
		}
		root, rel := remoteFolderPath(t.FilePath)
		if rel == "" {
			continue
		}
		// Reserve generated mount labels. Escape the escape prefix too so
		// adding a disk cannot change the identity of an existing directory.
		if first, _, hasDir := strings.Cut(rel, "/"); hasDir && (strings.HasPrefix(first, "媒体库 ") || strings.HasPrefix(first, "原目录 · ")) {
			rel = "原目录 · " + rel
		}
		if paths == nil {
			paths = make(map[string]string, len(rows))
		}
		if root != "" {
			if aliases == nil {
				aliases = map[string]map[string]int{}
				v, err := l.st.Setting(ctx, key)
				if err != nil {
					return nil, nil, err
				}
				if v != "" {
					if err = json.Unmarshal([]byte(v), &aliases); err != nil || aliases == nil {
						return nil, nil, fmt.Errorf("目录映射无效")
					}
				}
			}
			if aliases[src] == nil {
				aliases[src] = map[string]int{}
			}
			mounts := aliases[src]
			if _, ok := mounts[root]; !ok {
				mounts[root] = len(mounts) + 1
				changed = true
			}
			if n := mounts[root]; n > 1 {
				rel = fmt.Sprintf("媒体库 %d/%s", n, rel)
			}
		}
		sourcePaths[src] = true
		paths[t.Path] = rel
	}
	if changed {
		v, err := json.Marshal(aliases)
		if err != nil {
			return nil, nil, err
		}
		settings[key] = string(v)
	}
	return paths, settings, nil
}

const settingFolderScope = "library.folder_scope"

func folderScopeSignature(order []string, twins map[int64][]store.TrackRow) string {
	h := sha256.New()
	fmt.Fprintln(h, "folders-v3", order)
	for _, id := range slices.Sorted(maps.Keys(twins)) {
		for _, t := range twins[id] {
			fmt.Fprintf(h, "%d/%d/%q/%q\n", id, t.ID, t.Path, t.FilePath)
		}
	}
	return fmt.Sprintf("%x", h.Sum(nil))
}

// The normal change log covers single-row updates. A different canonical
// copy or source order can also change the paths of otherwise unchanged rows.
func (l *Library) publishFolderScope(ctx context.Context, order []string, twins map[int64][]store.TrackRow, settings map[string]string, remote bool, version int64) (int64, error) {
	sig := folderScopeSignature(order, twins)
	prev, err := l.st.Setting(ctx, settingFolderScope)
	if err != nil {
		return 0, err
	}
	if prev == sig && len(settings) == 0 {
		return version, nil
	}
	settings[settingFolderScope] = sig
	return l.st.PublishLibraryScope(ctx, settings, prev != sig && (prev != "" || remote), version)
}
