// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

// Command ktest checks the prototype filter from inside an Android device or
// emulator (run it with adb shell; its traffic goes through the VPN).
//
//	ktest -dns 10.0.2.3 get https://www.youtube.com https://example.com
//	ktest -dns 10.0.2.3 speed https://speed.cloudflare.com/__down?bytes=50000000
//	ktest -dns 10.0.2.3 hold https://www.youtube.com/   # slow read until cut
//	ktest -dns 10.0.2.3 keep https://www.youtube.com/   # is an open connection cut?
//	ktest -dns 10.0.2.3 dns [-tcp] crypto.cloudflare.com HTTPS  # one DNS query
//
// Build: GOOS=linux GOARCH=amd64 CGO_ENABLED=0 go build (x86_64 emulator) or
// GOARCH=arm64 (phone).
package main

import (
	"context"
	"crypto/tls"
	"flag"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"time"
)

var (
	dnsServer = flag.String("dns", "8.8.8.8", "DNS server to use (Android has no resolv.conf)")
	connectIP = flag.String("connect", "", "if set, connect to this IP instead of resolving (tests the TLS site-name check)")
)

func client(timeout time.Duration) *http.Client {
	r := &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			var d net.Dialer
			return d.DialContext(ctx, "udp", net.JoinHostPort(*dnsServer, "53"))
		},
	}
	d := &net.Dialer{Timeout: 10 * time.Second, Resolver: r}
	dial := d.DialContext
	if *connectIP != "" {
		dial = func(ctx context.Context, network, addr string) (net.Conn, error) {
			_, port, _ := net.SplitHostPort(addr)
			return d.DialContext(ctx, network, net.JoinHostPort(*connectIP, port))
		}
	}
	return &http.Client{
		Timeout: timeout,
		Transport: &http.Transport{
			DialContext:       dial,
			ForceAttemptHTTP2: true,
			TLSClientConfig:   &tls.Config{},
			DisableKeepAlives: true,
		},
	}
}

func get(urls []string) {
	c := client(15 * time.Second)
	for _, u := range urls {
		t := time.Now()
		resp, err := c.Get(u)
		if err != nil {
			fmt.Printf("FAIL %s after %v: %v\n", u, time.Since(t).Round(time.Millisecond), err)
			continue
		}
		n, _ := io.Copy(io.Discard, resp.Body)
		resp.Body.Close()
		fmt.Printf("OK   %s %d %dB in %v\n", u, resp.StatusCode, n, time.Since(t).Round(time.Millisecond))
	}
}

func speed(u string) {
	c := client(120 * time.Second)
	t := time.Now()
	resp, err := c.Get(u)
	if err != nil {
		fmt.Printf("FAIL %v\n", err)
		return
	}
	n, err := io.Copy(io.Discard, resp.Body)
	resp.Body.Close()
	d := time.Since(t)
	fmt.Printf("speed: %d bytes in %v = %.1f Mbit/s (err=%v)\n", n, d.Round(time.Millisecond), float64(n)*8/d.Seconds()/1e6, err)
}

// hold reads a response very slowly so the connection stays open, and reports
// when and how it ends.
func hold(u string) {
	c := client(0)
	resp, err := c.Get(u)
	if err != nil {
		fmt.Printf("FAIL %v\n", err)
		return
	}
	defer resp.Body.Close()
	fmt.Printf("holding %s (status %d)\n", u, resp.StatusCode)
	buf := make([]byte, 256)
	start := time.Now()
	var total int
	for {
		n, err := resp.Body.Read(buf)
		total += n
		if err != nil {
			fmt.Printf("ended after %v, %d bytes: %v\n", time.Since(start).Round(time.Millisecond), total, err)
			return
		}
		time.Sleep(500 * time.Millisecond)
	}
}

// watchConn reports when a connection's reads start failing (for example, the
// filter reset it).
type watchConn struct {
	net.Conn
	start time.Time
	once  bool
}

func (c *watchConn) Read(p []byte) (int, error) {
	n, err := c.Conn.Read(p)
	if err != nil && !c.once {
		c.once = true
		fmt.Printf("  connection to %v ended %v after start: %v\n", c.RemoteAddr(), time.Since(c.start).Round(time.Millisecond), err)
	}
	return n, err
}

// keep opens a keep-alive connection, then requests again after wait. If the
// filter cut the connection in between, the second request needs a new
// connection (and is blocked); otherwise it reuses the open one.
func keep(u string, wait time.Duration) {
	start := time.Now()
	c := client(15 * time.Second)
	tr := c.Transport.(*http.Transport)
	tr.DisableKeepAlives = false
	dial := tr.DialContext
	tr.DialContext = func(ctx context.Context, network, addr string) (net.Conn, error) {
		conn, err := dial(ctx, network, addr)
		if err != nil {
			return nil, err
		}
		fmt.Printf("  new connection to %v\n", conn.RemoteAddr())
		return &watchConn{Conn: conn, start: start}, nil
	}
	for i := 0; i < 2; i++ {
		resp, err := c.Get(u)
		if err != nil {
			fmt.Printf("request %d at %v: FAIL %v\n", i+1, time.Since(start).Round(time.Millisecond), err)
		} else {
			io.Copy(io.Discard, resp.Body)
			resp.Body.Close()
			fmt.Printf("request %d at %v: OK %d\n", i+1, time.Since(start).Round(time.Millisecond), resp.StatusCode)
		}
		if i == 0 {
			time.Sleep(wait)
		}
	}
}

func main() {
	flag.Parse()
	args := flag.Args()
	if len(args) < 2 {
		fmt.Fprintln(os.Stderr, "usage: ktest [-dns ip] get|speed|hold|keep URL... | dns [-tcp] NAME [TYPE]")
		os.Exit(2)
	}
	switch args[0] {
	case "get":
		get(args[1:])
	case "speed":
		speed(args[1])
	case "hold":
		hold(args[1])
	case "keep":
		keep(args[1], 15*time.Second)
	case "dns":
		lookup(args[1:])
	default:
		fmt.Fprintln(os.Stderr, "unknown command")
		os.Exit(2)
	}
}
