package voice

import (
	"encoding/binary"
	"errors"
	"math"
	"testing"
	"time"

	"trackferry/internal/audio"
)

func wav(rate, channels int, x []float64) []byte {
	b := make([]byte, 44)
	copy(b, "RIFF")
	copy(b[8:], "WAVEfmt ")
	le := binary.LittleEndian
	le.PutUint32(b[16:], 16)
	le.PutUint16(b[20:], 1)
	le.PutUint16(b[22:], uint16(channels))
	le.PutUint32(b[24:], uint32(rate))
	le.PutUint16(b[34:], 16)
	copy(b[36:], "data")
	le.PutUint32(b[40:], 0xffffffff) // as a recorder that streams leaves it
	for _, v := range x {
		for range channels {
			b = le.AppendUint16(b, uint16(int16(v*32767)))
		}
	}
	return b
}

func tone(rate int, hz, amp float64, d time.Duration) []float64 {
	x := make([]float64, int(d.Seconds()*float64(rate)))
	for i := range x {
		x[i] = amp * math.Sin(2*math.Pi*hz*float64(i)/float64(rate))
	}
	return x
}

func rms(x []float32) float64 {
	s := 0.0
	for _, v := range x {
		s += float64(v) * float64(v)
	}
	return math.Sqrt(s / float64(len(x)))
}

func TestPrepareEvensOutRecordings(t *testing.T) {
	t.Parallel()
	for _, c := range []struct {
		rate, channels int
		amp            float64
	}{{48000, 1, 0.02}, {44100, 2, 0.9}, {24000, 1, 0.1}, {16000, 1, 0.1}} {
		clip, err := Prepare(wav(c.rate, c.channels, tone(c.rate, 440, c.amp, 2*time.Second)), true)
		if err != nil {
			t.Fatal(c, err)
		}
		if d := clip.Spoken - 2*time.Second; d.Abs() > time.Millisecond {
			t.Fatal(c, clip.Spoken)
		}
		x, rate, err := decode(clip.WAV, time.Hour)
		if err != nil || rate != Rate || samples(len(x), rate) != clip.Length {
			t.Fatal(c, rate, err, clip.Length)
		}
		from := count(lead+gap) + len(bell())
		if r := rms(x[from+Rate/2 : from+Rate]); r < 0.12 || r > 0.16 {
			t.Fatalf("%v: loudness %.3f", c, r)
		}
		if r := rms(x[len(x)-count(tail)+10:]); r != 0 {
			t.Fatal("no silence at the end", r)
		}
	}
}

// What the lower rate cannot hold must be gone, not folded back into the voice.
func TestResampleDoesNotAlias(t *testing.T) {
	t.Parallel()
	x, _, _ := decode(wav(48000, 1, tone(48000, 16000, 0.5, time.Second)), time.Hour)
	if r := rms(resample(x, 48000, Rate)[1000:20000]); r > 0.002 {
		t.Fatalf("aliased at %.4f", r)
	}
	x, _, _ = decode(wav(48000, 1, tone(48000, 3000, 0.5, time.Second)), time.Hour)
	if r := rms(resample(x, 48000, Rate)[1000:20000]); math.Abs(r-0.5/math.Sqrt2) > 0.005 {
		t.Fatalf("speech changed: %.4f", r)
	}
}

func TestPrepareRefuses(t *testing.T) {
	t.Parallel()
	for _, c := range []struct {
		b    []byte
		want error
	}{
		{nil, ErrFormat}, {[]byte("RIFF....WAVEfmt "), ErrFormat}, {[]byte("not audio at all, really"), ErrFormat},
		{wav(24000, 1, tone(24000, 440, 0.2, 100*time.Millisecond)), ErrShort},
		{wav(24000, 1, make([]float64, 24000)), ErrSilent},
		{wav(8000, 1, tone(8000, 440, 0.2, 70*time.Second)), ErrLong},
		{wav(4000, 1, tone(4000, 440, 0.2, time.Second)), ErrFormat},
	} {
		if _, err := Prepare(c.b, false); !errors.Is(err, c.want) {
			t.Errorf("got %v, want %v", err, c.want)
		}
	}
}

func FuzzDecode(f *testing.F) {
	f.Add(wav(24000, 1, tone(24000, 440, 0.2, 10*time.Millisecond)))
	f.Fuzz(func(_ *testing.T, b []byte) { decode(b, time.Minute) })
}

func TestMP3(t *testing.T) {
	t.Parallel()
	b, err := MP3(wav(24000, 1, tone(24000, 440, 0.3, 2*time.Second)), time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	if m := audio.MP3Info(b, int64(len(b))); m.Kbps != 128 || m.SampleRate != 44100 || (m.Duration-2*time.Second).Abs() > 60*time.Millisecond {
		t.Fatalf("%+v", m)
	}
	// Every frame must begin where the one before it ends, or players skip.
	for at := 0; at < len(b); {
		if at+4 > len(b) || b[at] != 0xff || b[at+1] != 0xfb && b[at+1] != 0xfa {
			t.Fatal("no frame at", at)
		}
		at += 144*128000/44100 + int(b[at+2]>>1&1)
	}
	if _, err := MP3([]byte("no"), time.Minute); !errors.Is(err, ErrFormat) {
		t.Fatal(err)
	}
}

func BenchmarkMP3(b *testing.B) {
	in := wav(24000, 1, tone(24000, 440, 0.3, 10*time.Second))
	for range b.N {
		MP3(in, time.Minute)
	}
}
