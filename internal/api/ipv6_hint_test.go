package api

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"net"
	"net/url"
	"strings"
	"testing"
)

func TestIPv6HintOnlyWhenNothingButIPv6Reaches(t *testing.T) {
	old := lookupIP
	t.Cleanup(func() { lookupIP = old })
	lookupIP = func(_ context.Context, host string) ([]net.IPAddr, error) {
		switch host {
		case "v6.example.test":
			return []net.IPAddr{{IP: net.ParseIP("2001:db8::8")}}, nil
		case "dual.example.test":
			return []net.IPAddr{{IP: net.ParseIP("2001:db8::8")}, {IP: net.ParseIP("198.51.100.8")}}, nil
		}
		return nil, &net.DNSError{Err: "no such host", Name: host, IsNotFound: true}
	}
	s := &Server{}
	s.Config.Listen = "0.0.0.0:18561"
	s.Packaged = true
	for _, tc := range []struct {
		url  string
		want bool
	}{
		{"https://v6.example.test:18561", true},
		{"http://[2001:db8::8]:18561", true},
		{"https://dual.example.test", false},
		{"http://198.51.100.8:18561", false},
		{"https://missing.example.test", false},
		{"", false},
	} {
		got := s.ipv6Hint(t.Context(), tc.url)
		if (got != "") != tc.want {
			t.Errorf("%q: %q", tc.url, got)
		}
		if got != "" && !strings.Contains(got, "应用设置") {
			t.Errorf("packaged hint should point to the app settings: %q", got)
		}
	}
	s.Config.Listen = "[::]:18561"
	if got := s.ipv6Hint(t.Context(), "https://v6.example.test"); got != "" {
		t.Errorf("listening on IPv6 already: %q", got)
	}
	s.Config.Listen, s.Packaged = "0.0.0.0:18561", false
	if got := s.ipv6Hint(t.Context(), "https://v6.example.test"); !strings.Contains(got, "TRACKFERRY_LISTEN") {
		t.Errorf("docker hint should name the setting: %q", got)
	}
}

// Only a connection that never got through is blamed on IPv6; a certificate error or an
// HTTP answer means something is listening.
func TestConnectFailedOnlyForDialErrors(t *testing.T) {
	t.Parallel()
	dial := &net.OpError{Op: "dial", Net: "tcp", Err: &net.DNSError{Err: "refused"}}
	for _, tc := range []struct {
		err  error
		want bool
	}{
		{nil, false},
		{dial, true},
		{context.DeadlineExceeded, true},
		{&url.Error{Op: "Get", URL: "https://v6.example.test", Err: dial}, true},
		{&url.Error{Op: "Get", URL: "https://v6.example.test", Err: &tls.CertificateVerificationError{Err: x509.UnknownAuthorityError{}}}, false},
		{&url.Error{Op: "Get", URL: "https://v6.example.test", Err: x509.HostnameError{Host: "v6.example.test"}}, false},
	} {
		if got := connectFailed(tc.err); got != tc.want {
			t.Errorf("%v: got %v", tc.err, got)
		}
	}
}
