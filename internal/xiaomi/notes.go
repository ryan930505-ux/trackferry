package xiaomi

import "strings"

// noFLAC are models that cannot decode FLAC pushed to them, as users and other speaker
// projects (xiaomusic) found: such songs are fetched and then stay silent. Not LX06: it plays
// FLAC, as its owners found.
// probesFirst lists models seen to fetch a clip once and play only the fetch after it (#81, #87).
var probesFirst = map[string]bool{"L05B": true, "L05C": true}

// ProbesFirst reports whether a model fetches a clip once before the fetch it plays.
func ProbesFirst(hardware string) bool { return probesFirst[strings.ToUpper(hardware)] }

var noFLAC = map[string]bool{"L05B": true, "L05C": true, "LX05": true, "L16A": true}

// NoFLAC reports whether a model is known to stay silent on FLAC.
func NoFLAC(hardware string) bool { return noFLAC[strings.ToUpper(hardware)] }

// WantsMP3 is whether lossless songs reach a speaker as MP3: as switched on or off, and
// while nobody chose, when its model is known to stay silent on FLAC.
func WantsMP3(hardware string, on, off bool) bool { return on || !off && NoFLAC(hardware) }

// Note is something a speaker of this model does differently, shown on its card.
type Note struct {
	Kind string `json:"kind"` // flac | answer
	Text string `json:"text"`
}

// Notes lists what is known about a model's firmware that TrackFerry cannot change.
func Notes(hardware string) []Note {
	var out []Note
	h := strings.ToUpper(hardware)
	if noFLAC[h] {
		out = append(out, Note{"flac", "据用户反馈，这个型号放不了 FLAC 等无损格式，取了流也不出声。"})
	}
	if h == "OH2P" {
		out = append(out, Note{"answer", "小爱说话时打断不了，这是固件行为，只有按实体键能停。接管时会先把音量压到 0 再放歌，剩下的那句播报通常只有开头一两个字能听见。"})
	}
	return out
}
