package lists

import (
	"context"
	"encoding/json"
	"strings"
	"time"

	"trackferry/internal/library"
)

const settingRandomExcluded = "lists.random_excluded"

func (s *Service) loadRandomRules(ctx context.Context) error {
	value, err := s.St.Setting(ctx, settingRandomExcluded)
	if err != nil || value == "" {
		return err
	}
	if err := json.Unmarshal([]byte(value), &s.randomRules); err != nil {
		return err
	}
	s.applyRandomRules()
	return nil
}

func (s *Service) applyRandomRules() {
	paths := map[string]bool{}
	folders := map[string][]string{}
	for id, refs := range s.randomRules {
		if fid, ok := strings.CutPrefix(id, libFolderPrefix); ok && fid != "" {
			folders[fid] = refs
			continue
		}
		for _, ref := range refs {
			paths[ref] = true
		}
	}
	s.Lib.SetRandomRules(paths, folders)
}

// FolderRandomExcluded 查询文件夹自身的排除随机状态以及是否由祖先目录向下继承。
func (s *Service) FolderRandomExcluded(ctx context.Context, folderID string) (self bool, inheritedFrom *library.FolderBreadcrumb) {
	if folderID == "" || s.Lib == nil {
		return false, nil
	}
	self = s.RandomExcluded(ctx, FolderKey(folderID))
	ancestors := s.Lib.FolderAncestors(folderID)
	for i := len(ancestors) - 2; i >= 0; i-- {
		a := ancestors[i]
		if s.RandomExcluded(ctx, FolderKey(a.ID)) {
			hit := a
			return self, &hit
		}
	}
	return self, nil
}

// ExcludedFolderIDs 返回当前所有主动开启了不参与随机的文件夹 ID 集合。
func (s *Service) ExcludedFolderIDs() map[string]bool {
	s.randomMu.Lock()
	defer s.randomMu.Unlock()
	out := map[string]bool{}
	for id := range s.randomRules {
		if fid, ok := strings.CutPrefix(id, libFolderPrefix); ok && fid != "" {
			if id, active := s.Lib.ActiveFolder(fid); active {
				out[id] = true
			}
		}
	}
	return out
}

func (s *Service) randomListID(ctx context.Context, id string) string {
	if fid, ok := strings.CutPrefix(id, libFolderPrefix); ok && s.Lib != nil {
		base := strings.TrimSuffix(fid, recursiveSuffix)
		if strings.Contains(base, "@") {
			return id
		}
		return FolderKey(s.Lib.ScopeFolder(base)) + fid[len(base):]
	}
	if strings.ContainsAny(id, ":~") || s.Lib == nil {
		return id
	}
	if server := s.Lib.Active(ctx); server != nil {
		return server.Kind() + "~" + id
	}
	return id
}

func (s *Service) RandomExcluded(ctx context.Context, id string) bool {
	key := s.randomListID(ctx, id)
	s.randomMu.Lock()
	defer s.randomMu.Unlock()
	_, ok := s.randomRules[key]
	return ok
}

// SetRandomExcluded persists both the selection and its tracks. The last known members
// remain excluded while a linked music server is offline or the process is restarted.
func (s *Service) SetRandomExcluded(ctx context.Context, id string, on bool) error {
	id = s.randomListID(ctx, id)
	if fixedOnline(id) || id == "favorites" {
		return ErrReadOnly
	}
	s.randomMu.Lock()
	defer s.randomMu.Unlock()
	return s.saveRandomRule(ctx, id, on)
}

// saveRandomRule requires randomMu.
func (s *Service) saveRandomRule(ctx context.Context, id string, on bool) error {
	var refs []string
	if on {
		if fid, isFolder := strings.CutPrefix(id, libFolderPrefix); isFolder {
			if s.Lib == nil {
				return ErrNoList
			}
			raw, active := s.Lib.ActiveFolder(fid)
			if !active {
				return ErrNoList
			}
			paths, ok := s.Lib.FolderSubtreePaths(raw)
			if !ok {
				return ErrNoList
			}
			refs = paths
		} else {
			_, entries, err := s.Playlist(ctx, id)
			if err != nil {
				return err
			}
			for _, e := range entries {
				if path, ok := strings.CutPrefix(e.Ref, refLibrary); ok {
					refs = append(refs, path)
				}
				if e.Track != nil {
					refs = append(refs, e.Track.ListPath())
				}
			}
		}
	}
	old, had := s.randomRules[id]
	if on {
		if s.randomRules == nil {
			s.randomRules = map[string][]string{}
		}
		s.randomRules[id] = refs
	} else if had {
		delete(s.randomRules, id)
	} else {
		return nil
	}
	value, err := json.Marshal(s.randomRules)
	if err == nil {
		err = s.St.SetSetting(ctx, settingRandomExcluded, string(value))
	}
	if err != nil {
		if had {
			s.randomRules[id] = old
		} else {
			delete(s.randomRules, id)
		}
		return err
	}
	s.applyRandomRules()
	return nil
}

func (s *Service) refreshRandomRule(ctx context.Context, id string) {
	s.refreshStoredRule(ctx, s.randomListID(ctx, id))
}

func (s *Service) refreshStoredRule(ctx context.Context, id string) {
	s.randomMu.Lock()
	defer s.randomMu.Unlock()
	if _, ok := s.randomRules[id]; !ok {
		return
	}
	ctx, cancel := context.WithTimeout(context.WithoutCancel(ctx), 8*time.Second)
	defer cancel()
	if err := s.saveRandomRule(ctx, id, true); err != nil && s.Log != nil {
		s.Log.Warn("歌单　暂用上次的随机排除范围", "歌单", id, "原因", err)
	}
}

func (s *Service) refreshRandomRules(ctx context.Context) {
	s.randomMu.Lock()
	ids := make([]string, 0, len(s.randomRules))
	for id := range s.randomRules {
		if fid, ok := strings.CutPrefix(id, libFolderPrefix); ok {
			if _, active := s.Lib.ActiveFolder(fid); !active {
				continue
			}
		}
		ids = append(ids, id)
	}
	s.randomMu.Unlock()
	for _, id := range ids {
		if ctx.Err() != nil {
			return
		}
		s.refreshStoredRule(ctx, id)
	}
}
