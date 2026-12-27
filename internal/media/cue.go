package media

// CueSource is the identity available from the server's listing. It has
// no cut points. Size and rate here belong to the album, not the song.
type CueSource struct {
	Scope      string
	Format     string
	Size       int64
	Rate, Bits int
	DeclaredMS int64
	DTS        bool `json:",omitempty"` // standalone DTS uses the same verified MP3 path
}

// Cue is kept only for verified songs. A new scan generation gets its own
// cache key. Version identifies the actual audio, even across evictions.
type Cue struct {
	Source    CueSource
	CacheID   string
	Version   string
	MissingMS int64
	Local     *Local `json:"Local,omitempty"`
}

// FLACTags keeps only the extra CUE metadata needed to rebuild VORBIS_COMMENT.
type FLACTags struct {
	AlbumArtist string `json:"AlbumArtist,omitempty"`
	Date        string `json:"Date,omitempty"`
	Genre       string `json:"Genre,omitempty"`
}

// Local describes only a sample interval. The frame index belongs to the album.
type Local struct {
	Path                       string
	Size, Modified, Start, End int64
	WAV                        *WAV      `json:"WAV,omitempty"`
	FLAC                       *FLACTags `json:"FLAC,omitempty"`
	Sheet                      string
}
