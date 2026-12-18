package online

// 音源询问顺序定制（独立于上游的源注册逻辑）。
//
// v1.26 重写后源顺序只由注册先后决定，旧版的 SetOrder 被移除。这里补回：
// Service.srcs 同时驱动 Health 展示、搜索聚合与取流遍历（见 all()），
// 因此只要原地重排它，“排在前面的优先”就在界面和实际取流上同时生效。

// SetOrder 按 names 重排音源。
//
// names 里未知或重复的名字会被忽略；没有提到的源保持原有相对顺序追加在后面，
// 这样后续新增/热挂载的音源（例如洛雪）不会因为不在旧清单里而丢失。
func (s *Service) SetOrder(names []string) {
	s.mu.Lock()
	defer s.mu.Unlock()

	byName := make(map[string]*entry, len(s.srcs))
	for _, e := range s.srcs {
		byName[e.src.Name()] = e
	}

	next := make([]*entry, 0, len(s.srcs))
	used := make(map[string]bool, len(s.srcs))
	for _, name := range names {
		e, ok := byName[name]
		if !ok || used[name] {
			continue
		}
		next = append(next, e)
		used[name] = true
	}
	for _, e := range s.srcs {
		if name := e.src.Name(); !used[name] {
			next = append(next, e)
			used[name] = true
		}
	}
	s.srcs = next
}
