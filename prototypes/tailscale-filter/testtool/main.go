// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

// Command ktest checks the prototype filter from inside an Android device or
// emulator (run it with adb shell; its traffic goes through the VPN).
//
//	ktest -dns 10.0.2.3 get https://www.youtube.com https://example.com
//	ktest -dns 10.0.2.3 speed https://speed.cloudflare.com/__down?bytes=50000000
//	ktest -dns 10.0.2.3 hold https://www.youtube.com/   # slow read until cut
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

var dnsServer = flag.String("dns", "8.8.8.8", "DNS server to use (Android has no resolv.conf)")

func client(timeout time.Duration) *http.Client {
	r := &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			var d net.Dialer
			return d.DialContext(ctx, "udp", net.JoinHostPort(*dnsServer, "53"))
		},
	}
	d := &net.Dialer{Timeout: 10 * time.Second, Resolver: r}
	return &http.Client{
		Timeout: timeout,
		Transport: &http.Transport{
			DialContext:       d.DialContext,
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

func main() {
	flag.Parse()
	args := flag.Args()
	if len(args) < 2 {
		fmt.Fprintln(os.Stderr, "usage: ktest [-dns ip] get|speed|hold URL...")
		os.Exit(2)
	}
	switch args[0] {
	case "get":
		get(args[1:])
	case "speed":
		speed(args[1])
	case "hold":
		hold(args[1])
	default:
		fmt.Fprintln(os.Stderr, "unknown command")
		os.Exit(2)
	}
}
