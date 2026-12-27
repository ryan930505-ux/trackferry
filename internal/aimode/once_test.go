package aimode

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"slices"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"trackferry/internal/xiaomi"
)

func answering(t *testing.T) (*Service, *stalePauseSpeaker, *syncBuffer, chan string, *atomic.Pointer[chan struct{}]) {
	t.Helper()
	s, sp, logs := yielding(t)
	asked := make(chan string, 4)
	var hold atomic.Pointer[chan struct{}]
	model := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body struct{ Messages []Message }
		_ = json.NewDecoder(r.Body).Decode(&body)
		asked <- body.Messages[len(body.Messages)-1].Content
		if c := hold.Load(); c != nil {
			select {
			case <-*c:
			case <-r.Context().Done():
				return
			}
		}
		_, _ = w.Write([]byte(`{"choices":[{"message":{"content":"大约三十八万公里。"}}]}`))
	}))
	t.Cleanup(model.Close)
	cfg := s.View().Config
	cfg.Chat.URL, cfg.WaitCue, cfg.Music = model.URL, false, false
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	return s, sp, logs, asked, &hold
}

func hears(s *Service, t *testing.T, query string) bool {
	t.Helper()
	return s.Accept(t.Context(), "play", xiaomi.Record{Query: query, Time: time.Now().UnixMilli()})
}

func waitFor(t *testing.T, what string, ok func() bool) {
	t.Helper()
	for end := time.Now().Add(12 * time.Second); !ok(); time.Sleep(10 * time.Millisecond) {
		if time.Now().After(end) {
			t.Fatal("timed out: " + what)
		}
	}
}

func next[T any](t *testing.T, c <-chan T) (v T) {
	t.Helper()
	select {
	case v = <-c:
	case <-time.After(12 * time.Second):
		t.Fatal("timed out")
	}
	return v
}

// 「请问……」只问这一句：直接答，不说「已进入」「已退出」，也不替人开麦，勾了继续收音也一样。
func TestTriggerAnswersOneQuestionAndEnds(t *testing.T) {
	t.Parallel()
	s, sp, logs, asked, _ := answering(t)
	if !hears(s, t, "小爱同学，请问，月亮离地球多远") {
		t.Fatal("not accepted")
	}
	if q := next(t, asked); q != "月亮离地球多远" {
		t.Fatal(q)
	}
	if said := next(t, sp.speak); said != "大约三十八万公里。" {
		t.Fatal(said)
	}
	waitFor(t, "end", func() bool { return len(s.View().Active) == 0 })
	time.Sleep(200 * time.Millisecond)
	if len(sp.speak) != 0 || len(sp.wake) != 0 {
		t.Fatal("something was said or the mic opened after the answer")
	}
	for _, leak := range []string{"月亮", "公里", "=1000"} {
		if strings.Contains(logs.String(), leak) {
			t.Fatal("leaked", leak, logs.String())
		}
	}
	for _, fact := range []string{"型号=L05B", "只问一句=true", "播报前播放器", "判断=暂停不动，当空闲", "有曲目=true"} {
		if !strings.Contains(logs.String(), fact) {
			t.Errorf("log lacks %s:\n%s", fact, logs.String())
		}
	}
}

func TestTriggerNeedsAQuestion(t *testing.T) {
	t.Parallel()
	s, _, _, _, _ := answering(t)
	for _, q := range []string{"请问", "小爱同学请问", "月亮离地球多远", "我请问你"} {
		if hears(s, t, q) {
			t.Fatal("accepted", q)
		}
	}
}

// 已经在对话里，「请问」只是普通的话：对话照常继续，不会变成问一句就结束。
func TestTriggerInsideAConversationKeepsIt(t *testing.T) {
	t.Parallel()
	s, sp, _, asked, _ := answering(t)
	if !hears(s, t, s.View().Config.Phrase) {
		t.Fatal("not entered")
	}
	next(t, sp.speak)
	next(t, sp.wake)
	waitFor(t, "listening", func() bool { return s.Listening("play") })
	if !hears(s, t, "请问月亮离地球多远") {
		t.Fatal("question not accepted")
	}
	next(t, asked)
	next(t, sp.speak)
	next(t, sp.wake)
	waitFor(t, "still in the conversation", func() bool { return s.Listening("play") })
	s.Stop("play")
}

// 等回答时换了个问题，只答后一个；说退出就安静地停下。
func TestTriggerReplacesAndExitIsSilent(t *testing.T) {
	t.Parallel()
	s, sp, _, asked, hold := answering(t)
	gate := make(chan struct{})
	hold.Store(&gate)
	hears(s, t, "请问第一个问题")
	next(t, asked)
	time.Sleep(5 * time.Millisecond)
	if !hears(s, t, "请问第二个问题") {
		t.Fatal("second question not accepted")
	}
	if q := next(t, asked); q != "第二个问题" {
		t.Fatal(q)
	}
	time.Sleep(5 * time.Millisecond)
	if !hears(s, t, "退出AI模式") {
		t.Fatal("exit not accepted")
	}
	close(gate)
	time.Sleep(1500 * time.Millisecond)
	if len(sp.speak) != 0 || len(s.View().Active) != 0 {
		t.Fatal("answered or said farewell after the exit")
	}
}

func TestTriggersAreValidatedAndSurviveOldClients(t *testing.T) {
	t.Parallel()
	s, _, _ := yielding(t)
	cfg := s.View().Config
	if !slices.Contains(cfg.Triggers, "请问") {
		t.Fatal(cfg.Triggers)
	}
	for _, bad := range []string{"问", "播放", "我想听", "下一首", "退出AI模式", cfg.Phrase, "一二三四五六七八九十一"} {
		c := cfg
		c.Triggers = []string{bad}
		if s.Save(c) == nil {
			t.Error("accepted", bad)
		}
	}
	cfg.Triggers = []string{" 请教 ", "请教", ""}
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	cfg.Triggers = nil // 旧客户端不带这个字段
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	if got := s.View().Config.Triggers; !slices.Equal(got, []string{"请教"}) {
		t.Fatal(got)
	}
	cfg.Triggers = []string{}
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	again, err := New(s.path, nil, nil, nil)
	if err != nil || again.cfg.Triggers == nil || len(again.cfg.Triggers) != 0 {
		t.Fatal("turned-off triggers came back", err, again.cfg.Triggers)
	}
	raw, _ := os.ReadFile(s.path)
	var old map[string]any
	_ = json.Unmarshal(raw, &old)
	delete(old, "triggers")
	raw, _ = json.Marshal(old)
	_ = os.WriteFile(s.path, raw, 0o600)
	if again, err = New(s.path, nil, nil, nil); err != nil || len(again.cfg.Triggers) == 0 {
		t.Fatal("an older file has no triggers", err)
	}
}
