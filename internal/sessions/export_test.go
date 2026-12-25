package sessions

// InMemory 是内存里现在有几份会话。
func (s *Service) InMemory() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.open)
}
