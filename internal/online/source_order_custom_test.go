package online

import (
	"context"
	"reflect"
	"testing"
)

type orderStubSource struct{ name string }

func (o *orderStubSource) Name() string                                  { return o.name }
func (o *orderStubSource) Search(context.Context, string) ([]Candidate, error) { return nil, nil }
func (o *orderStubSource) Resolve(context.Context, Candidate) (string, error)  { return "", nil }

func healthNames(s *Service) []string {
	hs := s.Health()
	out := make([]string, 0, len(hs))
	for _, h := range hs {
		out = append(out, h.Source)
	}
	return out
}

func TestSetOrderReorders(t *testing.T) {
	s := New(nil, nil, &orderStubSource{"a"}, &orderStubSource{"b"}, &orderStubSource{"c"})

	s.SetOrder([]string{"c", "a", "b"})
	if got := healthNames(s); !reflect.DeepEqual(got, []string{"c", "a", "b"}) {
		t.Fatalf("重排后顺序 = %v, 期望 [c a b]", got)
	}
}

func TestSetOrderIgnoresUnknownDuplicatesAndAppendsMissing(t *testing.T) {
	s := New(nil, nil, &orderStubSource{"a"}, &orderStubSource{"b"}, &orderStubSource{"c"})

	// ghost 不存在、b 重复出现；只明确排了 b，其余 a/c 保持原相对顺序追加。
	s.SetOrder([]string{"ghost", "b", "b"})
	if got := healthNames(s); !reflect.DeepEqual(got, []string{"b", "a", "c"}) {
		t.Fatalf("容错重排 = %v, 期望 [b a c]", got)
	}
}

func TestSetOrderEmptyKeepsOriginal(t *testing.T) {
	s := New(nil, nil, &orderStubSource{"a"}, &orderStubSource{"b"})
	s.SetOrder(nil)
	if got := healthNames(s); !reflect.DeepEqual(got, []string{"a", "b"}) {
		t.Fatalf("空清单不应改变顺序, 得到 %v", got)
	}
}
