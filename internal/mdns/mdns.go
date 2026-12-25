// Package mdns 在局域网里广播一项服务，只走 IPv4。
//
// 以前用的 zeroconf 库无论怎样都会同时在 IPv6 上开 5353 端口。飞牛多半有公网 IPv6，
// 这等于把端口放到了互联网上，应用中心审核也不允许。电视和手机找服务端只需要 IPv4 组播，
// 这里就只做这一件事：加入 224.0.0.251，回答对这项服务的询问，上线时报一声、下线时说再见。
package mdns

import (
	"errors"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/miekg/dns"
	"golang.org/x/net/ipv4"
)

// Service 是要广播的一项服务。IPs 里的 IPv6 地址作为 AAAA 记录带上，但应答始终只走 IPv4。
type Service struct {
	Instance string   // 实例名，如 "TrackFerry 1a2b3c"
	Service  string   // 服务类型，如 "_trackferry._tcp"
	Host     string   // 主机名，如 "trackferry-1a2b3c.local."
	Port     int      // 服务端口
	IPs      []net.IP // 服务所在的地址
	Text     []string // TXT 记录
}

const (
	domain = "local."
	ttl    = 120
	port   = 5353
)

var group = &net.UDPAddr{IP: net.IPv4(224, 0, 0, 251), Port: port}

// Server 是正在广播的一项服务，Shutdown 后停止。
type Server struct {
	svc   Service
	conn  *ipv4.PacketConn
	raw   *net.UDPConn
	ifs   []net.Interface
	once  sync.Once
	quit  chan struct{}
	done  sync.WaitGroup
	names names
}

type names struct{ service, instance, host string }

func (s Service) names() names {
	return names{
		service:  dns.Fqdn(strings.Trim(s.Service, ".") + "." + domain),
		instance: dns.Fqdn(s.Instance + "." + strings.Trim(s.Service, ".") + "." + domain),
		host:     dns.Fqdn(strings.TrimSuffix(s.Host, ".")),
	}
}

// Announce 在给出的网卡上（为空则所有支持组播的网卡）开始广播。只监听 IPv4。
func Announce(svc Service, ifaces []net.Interface) (*Server, error) {
	if svc.Instance == "" || svc.Service == "" || svc.Host == "" || svc.Port <= 0 || len(svc.IPs) == 0 {
		return nil, errors.New("mdns: 服务信息不全")
	}
	if len(ifaces) == 0 {
		ifaces = multicastInterfaces()
	}
	// 绑在组播地址上：只收组播包，不在本机的单播地址上开 5353；Go 会顺带设好端口复用，
	// 和系统自带的 avahi 共存。
	raw, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(224, 0, 0, 0), Port: port})
	if err != nil {
		return nil, err
	}
	conn := ipv4.NewPacketConn(raw)
	var joined []net.Interface
	for _, iface := range ifaces {
		if err := conn.JoinGroup(&iface, group); err == nil {
			joined = append(joined, iface)
		}
	}
	if len(joined) == 0 {
		raw.Close()
		return nil, errors.New("mdns: 没有能加入组播的网卡")
	}
	_ = conn.SetControlMessage(ipv4.FlagInterface, true)
	_ = conn.SetMulticastTTL(255)
	_ = conn.SetMulticastLoopback(true)
	s := &Server{svc: svc, conn: conn, raw: raw, ifs: joined, quit: make(chan struct{}), names: svc.names()}
	s.done.Add(2)
	go s.receive()
	go s.introduce()
	return s, nil
}

// Shutdown 说再见并停止广播。可以重复调用。
func (s *Server) Shutdown() {
	s.once.Do(func() {
		close(s.quit)
		s.multicast(s.records(0), 0)
		s.raw.Close()
		s.done.Wait()
	})
}

// introduce 上线时报两次，间隔一秒，让已经在找的设备马上看到。
func (s *Server) introduce() {
	defer s.done.Done()
	for i := 0; i < 2; i++ {
		s.multicast(s.records(ttl), 0)
		select {
		case <-s.quit:
			return
		case <-time.After(time.Second):
		}
	}
}

func (s *Server) receive() {
	defer s.done.Done()
	buf := make([]byte, 9000)
	for {
		n, cm, from, err := s.conn.ReadFrom(buf)
		if err != nil {
			select {
			case <-s.quit:
				return
			default:
			}
			if errors.Is(err, net.ErrClosed) {
				return
			}
			continue
		}
		var q dns.Msg
		if q.Unpack(buf[:n]) != nil {
			continue
		}
		reply, unicast := s.answer(&q, from.(*net.UDPAddr).Port)
		if reply == nil {
			continue
		}
		ifIndex := 0
		if cm != nil {
			ifIndex = cm.IfIndex
		}
		if unicast {
			if b, err := reply.Pack(); err == nil {
				_, _ = s.conn.WriteTo(b, nil, from)
			}
		} else {
			s.multicast(reply, ifIndex)
		}
	}
}

// answer 回答一条询问。回给谁按 RFC 6762：源端口不是 5353 的老式查询，或问题里要求单播的，
// 直接回给对方，其余发到组播。
func (s *Server) answer(q *dns.Msg, fromPort int) (*dns.Msg, bool) {
	if q.Response || q.Opcode != dns.OpcodeQuery || len(q.Question) == 0 {
		return nil, false
	}
	legacy := fromPort != port
	unicast := legacy
	var answers, extra []dns.RR
	for _, question := range q.Question {
		if question.Qclass&0x8000 != 0 {
			unicast = true
		}
		a, e := s.match(question)
		answers = append(answers, a...)
		extra = append(extra, e...)
	}
	if len(answers) == 0 {
		return nil, false
	}
	reply := &dns.Msg{MsgHdr: dns.MsgHdr{Response: true, Authoritative: true}, Answer: answers, Extra: dedupe(extra, answers)}
	if legacy {
		reply.Id = q.Id
		reply.Question = q.Question
	}
	return reply, unicast
}

func (s *Server) match(q dns.Question) (answers, extra []dns.RR) {
	name := strings.ToLower(q.Name)
	n := s.names
	all := q.Qtype == dns.TypeANY
	switch {
	case name == "_services._dns-sd._udp."+domain && (q.Qtype == dns.TypePTR || all):
		return []dns.RR{s.ptr("_services._dns-sd._udp."+domain, n.service, ttl)}, nil
	case name == strings.ToLower(n.service) && (q.Qtype == dns.TypePTR || all):
		return []dns.RR{s.ptr(n.service, n.instance, ttl)}, append([]dns.RR{s.srv(ttl), s.txt(ttl)}, s.addrs(ttl)...)
	case name == strings.ToLower(n.instance):
		switch q.Qtype {
		case dns.TypeSRV:
			return []dns.RR{s.srv(ttl)}, append([]dns.RR{s.txt(ttl)}, s.addrs(ttl)...)
		case dns.TypeTXT:
			return []dns.RR{s.txt(ttl)}, nil
		case dns.TypeANY:
			return []dns.RR{s.srv(ttl), s.txt(ttl)}, s.addrs(ttl)
		}
	case name == strings.ToLower(n.host):
		var out []dns.RR
		for _, rr := range s.addrs(ttl) {
			if all || rr.Header().Rrtype == q.Qtype {
				out = append(out, rr)
			}
		}
		return out, nil
	}
	return nil, nil
}

// records 是上线、下线时主动发的全部记录；ttl 为 0 表示再见。
func (s *Server) records(t uint32) *dns.Msg {
	msg := &dns.Msg{MsgHdr: dns.MsgHdr{Response: true, Authoritative: true}}
	msg.Answer = append([]dns.RR{s.ptr(s.names.service, s.names.instance, t), s.srv(t), s.txt(t)}, s.addrs(t)...)
	return msg
}

func (s *Server) multicast(msg *dns.Msg, ifIndex int) {
	b, err := msg.Pack()
	if err != nil {
		return
	}
	for _, iface := range s.ifs {
		if ifIndex != 0 && iface.Index != ifIndex {
			continue
		}
		_, _ = s.conn.WriteTo(b, &ipv4.ControlMessage{IfIndex: iface.Index}, group)
	}
}

func header(name string, rrtype uint16, t uint32, flush bool) dns.RR_Header {
	class := uint16(dns.ClassINET)
	if flush {
		class |= 0x8000
	}
	return dns.RR_Header{Name: name, Rrtype: rrtype, Class: class, Ttl: t}
}

func (s *Server) ptr(name, target string, t uint32) dns.RR {
	return &dns.PTR{Hdr: header(name, dns.TypePTR, t, false), Ptr: target}
}

func (s *Server) srv(t uint32) dns.RR {
	return &dns.SRV{Hdr: header(s.names.instance, dns.TypeSRV, t, true), Port: uint16(s.svc.Port), Target: s.names.host}
}

func (s *Server) txt(t uint32) dns.RR {
	return &dns.TXT{Hdr: header(s.names.instance, dns.TypeTXT, t, true), Txt: s.svc.Text}
}

func (s *Server) addrs(t uint32) []dns.RR {
	var out []dns.RR
	for _, ip := range s.svc.IPs {
		if v4 := ip.To4(); v4 != nil {
			out = append(out, &dns.A{Hdr: header(s.names.host, dns.TypeA, t, true), A: v4})
		} else if ip.To16() != nil {
			out = append(out, &dns.AAAA{Hdr: header(s.names.host, dns.TypeAAAA, t, true), AAAA: ip})
		}
	}
	return out
}

func dedupe(extra, answers []dns.RR) []dns.RR {
	seen := map[string]bool{}
	for _, rr := range answers {
		seen[rr.String()] = true
	}
	var out []dns.RR
	for _, rr := range extra {
		if !seen[rr.String()] {
			seen[rr.String()] = true
			out = append(out, rr)
		}
	}
	return out
}

func multicastInterfaces() []net.Interface {
	list, _ := net.Interfaces()
	var out []net.Interface
	for _, iface := range list {
		if iface.Flags&net.FlagUp != 0 && iface.Flags&net.FlagMulticast != 0 {
			out = append(out, iface)
		}
	}
	return out
}
