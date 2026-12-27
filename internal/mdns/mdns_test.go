package mdns

import (
	"context"
	"net"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/grandcat/zeroconf"
	"github.com/miekg/dns"
)

func testService() Service {
	return Service{Instance: "TrackFerry 1a2b3c", Service: "_trackferry._tcp", Host: "trackferry-1a2b3c.local.",
		Port: 18562, IPs: []net.IP{net.ParseIP("192.168.31.20"), net.ParseIP("2001:db8::20")}, Text: []string{"id=1a2b3c", "port=18561"}}
}

func ask(name string, qtype uint16) *dns.Msg {
	m := new(dns.Msg)
	m.SetQuestion(name, qtype)
	m.Id = 0
	return m
}

func TestAnswersWhatATelevisionAsks(t *testing.T) {
	t.Parallel()
	s := &Server{svc: testService(), names: testService().names()}

	reply, unicast := s.answer(ask("_trackferry._tcp.local.", dns.TypePTR), port)
	if reply == nil || unicast {
		t.Fatalf("PTR reply %v unicast %v", reply, unicast)
	}
	ptr := reply.Answer[0].(*dns.PTR)
	if ptr.Ptr != "TrackFerry 1a2b3c._trackferry._tcp.local." {
		t.Fatalf("ptr %q", ptr.Ptr)
	}
	var kinds []uint16
	for _, rr := range reply.Extra {
		kinds = append(kinds, rr.Header().Rrtype)
	}
	for _, want := range []uint16{dns.TypeSRV, dns.TypeTXT, dns.TypeA, dns.TypeAAAA} {
		if !slices.Contains(kinds, want) {
			t.Fatalf("extra lacks %s: %v", dns.TypeToString[want], reply.Extra)
		}
	}

	// 老式查询（源端口不是 5353）直接回给对方，并带上原来的编号和问题
	q := ask("trackferry-1a2b3c.local.", dns.TypeA)
	q.Id = 77
	reply, unicast = s.answer(q, 40000)
	if reply == nil || !unicast || reply.Id != 77 || len(reply.Question) != 1 || len(reply.Answer) != 1 {
		t.Fatalf("legacy reply %v unicast %v", reply, unicast)
	}
	if a := reply.Answer[0].(*dns.A); !a.A.Equal(net.ParseIP("192.168.31.20")) {
		t.Fatalf("A %v", a.A)
	}

	// 要求单播的问题（QU 位）也单播回去
	q = ask("TrackFerry 1a2b3c._trackferry._tcp.local.", dns.TypeSRV)
	q.Question[0].Qclass |= 0x8000
	if reply, unicast = s.answer(q, port); reply == nil || !unicast || reply.Answer[0].(*dns.SRV).Port != 18562 {
		t.Fatalf("QU reply %v unicast %v", reply, unicast)
	}

	// 别人的服务和别人的回答都不理
	if reply, _ = s.answer(ask("_googlecast._tcp.local.", dns.TypePTR), port); reply != nil {
		t.Fatalf("answered someone else's service: %v", reply)
	}
	other := ask("_trackferry._tcp.local.", dns.TypePTR)
	other.Response = true
	if reply, _ = s.answer(other, port); reply != nil {
		t.Fatalf("answered a response: %v", reply)
	}
}

func TestGoodbyeCarriesZeroTTL(t *testing.T) {
	t.Parallel()
	s := &Server{svc: testService(), names: testService().names()}
	for _, rr := range s.records(0).Answer {
		if rr.Header().Ttl != 0 {
			t.Fatalf("goodbye with ttl: %v", rr)
		}
	}
}

// 在本机真开一次：只开 IPv4 的 5353，标准的 mDNS 客户端能找到它。
func TestAnnouncesOnIPv4OnlyAndIsFound(t *testing.T) {
	t.Parallel()
	svc := testService()
	svc.IPs = []net.IP{net.ParseIP("192.168.31.20")}
	srv, err := Announce(svc, nil)
	if err != nil {
		t.Skipf("本机不能组播：%v", err)
	}
	defer srv.Shutdown()
	if addr := srv.raw.LocalAddr().(*net.UDPAddr); addr.IP.To4() == nil {
		t.Fatalf("listening on %v, want IPv4 only", addr)
	}

	r, err := zeroconf.NewResolver(zeroconf.SelectIPTraffic(zeroconf.IPv4))
	if err != nil {
		t.Skipf("本机不能组播：%v", err)
	}
	entries := make(chan *zeroconf.ServiceEntry, 4)
	ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
	defer cancel()
	if err := r.Browse(ctx, "_trackferry._tcp", "local.", entries); err != nil {
		t.Skipf("本机不能组播：%v", err)
	}
	for e := range entries {
		if strings.ReplaceAll(e.Instance, `\ `, " ") == svc.Instance { // 客户端把空格转义成 "\ "
			if e.Port != 18562 || len(e.AddrIPv4) == 0 || !e.AddrIPv4[0].Equal(svc.IPs[0]) || !slices.Contains(e.Text, "id=1a2b3c") {
				t.Fatalf("found %+v", e)
			}
			return
		}
	}
	t.Skip("本机组播收不到自己发的包，跳过真机广播检查")
}
