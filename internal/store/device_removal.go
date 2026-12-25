package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"slices"
	"strings"
	"time"
)

// Settings that name speakers; they are kept right when a speaker is deleted or moves.
const (
	SettingPlayMode   = "play.mode." // followed by the device id
	SettingPushConfig = "push.config"
)

// ErrInAccount means the speaker still belongs to the Xiaomi account and cannot be deleted.
var ErrInAccount = errors.New("speaker is still in the account")

func execAll(ctx context.Context, tx *sql.Tx, stmts [][]any) error {
	for _, s := range stmts {
		if _, err := tx.ExecContext(ctx, s[0].(string), s[1:]...); err != nil {
			return err
		}
	}
	return nil
}

// DeleteDevice removes a speaker that is no longer in the account, with its settings, alarms,
// alarm grants and stereo pair. What it heard and played stays, under the name it had. If it
// ever returns to the account it starts as a new speaker.
//
// emptyAt is when the account was found to have no speakers at all, zero if it was not: SyncDevices
// is not told of an empty list, so those last seen before it count as gone too. also is what has to
// go with the speaker outside the database: if it fails, nothing is deleted.
func (s *Store) DeleteDevice(ctx context.Context, id string, emptyAt, now time.Time, also func() error) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	d, err := scanDevice(tx.QueryRowContext(ctx, "SELECT "+deviceCols+" FROM devices WHERE device_id = ?", id))
	if errors.Is(err, sql.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	if d.InAccount && !d.LastSeenAt.Before(emptyAt) {
		return ErrInAccount
	}
	if err := execAll(ctx, tx, [][]any{
		{"DELETE FROM alarms WHERE device_id = ?", id},
		{"DELETE FROM stereo_pairs WHERE lead_device_id = ? OR peer_device_id = ?", id, id},
	}); err != nil {
		return err
	}
	if err := replacePushSpeaker(ctx, tx, id, ""); err != nil {
		return err
	}
	if err := dropDevice(ctx, tx, id, "", now); err != nil {
		return err
	}
	if also != nil {
		if err := also(); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// dropDevice removes a speaker's own rows and remembers its name for the history.
func dropDevice(ctx context.Context, tx *sql.Tx, id, movedTo string, now time.Time) error {
	return execAll(ctx, tx, [][]any{
		{`INSERT INTO removed_devices(device_id, name, moved_to, removed_at)
			SELECT device_id, COALESCE(NULLIF(alias, ''), name), ?, ? FROM devices WHERE device_id = ?
			ON CONFLICT(device_id) DO UPDATE SET name = excluded.name, moved_to = excluded.moved_to, removed_at = excluded.removed_at`, movedTo, ts(now), id},
		{"DELETE FROM alarm_grants WHERE device_id = ?", id},
		{"DELETE FROM pending_volume WHERE device_id = ?", id},
		{"DELETE FROM settings WHERE key = ?", SettingPlayMode + id},
		{"DELETE FROM devices WHERE device_id = ?", id},
	})
}

// pushSpeakers reads the settings of pushing audio, and the speakers they name.
func pushSpeakers(ctx context.Context, tx *sql.Tx) (cfg map[string]json.RawMessage, speakers []string, err error) {
	var raw string
	err = tx.QueryRowContext(ctx, "SELECT value FROM settings WHERE key = ?", SettingPushConfig).Scan(&raw)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil, nil
	}
	if err != nil {
		return nil, nil, err
	}
	if json.Unmarshal([]byte(raw), &cfg) != nil || json.Unmarshal(cfg["speakers"], &speakers) != nil {
		return nil, nil, nil // unreadable: nothing in it names a speaker
	}
	return cfg, speakers, nil
}

// replacePushSpeaker takes a speaker off the list that may be pushed to, or puts another in its
// place. An empty list means every speaker, so when the last one goes pushing is switched off.
func replacePushSpeaker(ctx context.Context, tx *sql.Tx, id, with string) error {
	cfg, speakers, err := pushSpeakers(ctx, tx)
	if err != nil || !slices.Contains(speakers, id) {
		return err
	}
	kept := []string{}
	for _, v := range speakers {
		if v == id {
			v = with
		}
		if v != "" && !slices.Contains(kept, v) {
			kept = append(kept, v)
		}
	}
	if len(kept) == 0 {
		cfg["enabled"] = json.RawMessage("false")
	}
	if cfg["speakers"], err = json.Marshal(kept); err != nil {
		return err
	}
	b, err := json.Marshal(cfg)
	if err != nil {
		return err
	}
	_, err = tx.ExecContext(ctx, "UPDATE settings SET value = ? WHERE key = ?", string(b), SettingPushConfig)
	return err
}

// rejoin finds speakers of the account that are an earlier one linked again under a new device
// id, and hands them what belonged to it. The proof taken is miot_did, the id Xiaomi's cloud
// addresses the hardware by, and only while nothing speaks against it: names and models are no
// proof, a home may have several alike. In any doubt both records stay, for the user to sort out.
func rejoin(ctx context.Context, tx *sql.Tx, found []DiscoveredDevice, now time.Time) (map[string]string, error) {
	first, unsure := map[string]DiscoveredDevice{}, map[string]bool{} // by did
	byID := map[string]DiscoveredDevice{}
	for _, d := range found {
		if o, ok := first[d.MiotDID]; ok && o.DeviceID != d.DeviceID {
			unsure[d.MiotDID] = true
		}
		first[d.MiotDID] = d
		if o, ok := byID[d.DeviceID]; ok && o != d { // one speaker listed twice, differently
			unsure[d.MiotDID], unsure[o.MiotDID] = true, true
		}
		byID[d.DeviceID] = d
	}
	moved := map[string]string{}
	for did, d := range first {
		if v := strings.TrimSpace(did); v == "" || v == "0" || unsure[did] {
			continue
		}
		old, err := earlier(ctx, tx, d)
		if err != nil {
			return nil, err
		}
		if old == "" {
			continue
		}
		if err := moveDevice(ctx, tx, old, d.DeviceID, now); err != nil {
			return nil, err
		}
		moved[old] = d.DeviceID
	}
	return moved, nil
}

// earlier returns the record a speaker of the account had before it was linked again, or "".
// They have to be the only two with this miot_did, of the same account and model, and never in
// the account together. And nobody may have set up the new one yet: its settings would be lost.
func earlier(ctx context.Context, tx *sql.Tx, found DiscoveredDevice) (string, error) {
	rows, err := tx.QueryContext(ctx, "SELECT "+deviceCols+" FROM devices WHERE miot_did = ? ORDER BY in_account", found.MiotDID)
	if err != nil {
		return "", err
	}
	defer rows.Close()
	var both []Device
	for rows.Next() {
		d, err := scanDevice(rows)
		if err != nil {
			return "", err
		}
		both = append(both, d)
	}
	if err := rows.Err(); err != nil || len(both) != 2 {
		return "", err
	}
	old, d := both[0], both[1]
	if old.InAccount || d.DeviceID != found.DeviceID || !old.LastSeenAt.Before(d.FirstSeenAt) ||
		d.Account == "" || old.Account != d.Account || d.Hardware == "" || old.Hardware != d.Hardware || old.Model != d.Model {
		return "", nil
	}
	if used, err := setUp(ctx, tx, d); err != nil || used {
		return "", err
	}
	return old.DeviceID, nil
}

// setUp reports whether somebody chose anything for a speaker. What was learned does not count.
func setUp(ctx context.Context, tx *sql.Tx, d Device) (bool, error) {
	if d.Mode != ModeOff || d.Hush != "" || d.MP3 || d.MP3Off || d.CoverAudioID != "" || d.RoutePin != "" {
		return true, nil
	}
	_, speakers, err := pushSpeakers(ctx, tx)
	if err != nil || slices.Contains(speakers, d.DeviceID) {
		return true, err
	}
	var used bool
	err = tx.QueryRowContext(ctx, `SELECT EXISTS (SELECT 1 FROM alarms WHERE device_id = ?1) OR EXISTS (SELECT 1 FROM alarm_grants WHERE device_id = ?1)
		OR EXISTS (SELECT 1 FROM stereo_pairs WHERE ?1 IN (lead_device_id, peer_device_id)) OR EXISTS (SELECT 1 FROM settings WHERE key = ?2)`,
		d.DeviceID, SettingPlayMode+d.DeviceID).Scan(&used)
	return used, err
}

// moveDevice hands what belonged to old over to id, which nobody set up yet, and drops old. Alarms
// stay on or off as they were. Alarm grants are not moved: they ended when the speaker left the account.
func moveDevice(ctx context.Context, tx *sql.Tx, old, id string, now time.Time) error {
	if err := execAll(ctx, tx, [][]any{
		{`UPDATE devices SET (mode, hush, mp3, cover_audio_id, route_pin, route_learned, route_streak, play_api_learned, play_api_streak) =
			(SELECT mode, hush, mp3, cover_audio_id, route_pin, route_learned, route_streak, play_api_learned, play_api_streak FROM devices WHERE device_id = ?)
			WHERE device_id = ?`, old, id},
		{"UPDATE alarms SET device_id = ? WHERE device_id = ?", id, old},
		{"UPDATE stereo_pairs SET lead_device_id = ? WHERE lead_device_id = ?", id, old},
		{"UPDATE stereo_pairs SET peer_device_id = ? WHERE peer_device_id = ?", id, old},
		{"INSERT INTO settings(key, value) SELECT ?, value FROM settings WHERE key = ?", SettingPlayMode + id, SettingPlayMode + old},
		{"INSERT OR IGNORE INTO pending_volume(device_id, volume, set_ms) SELECT ?, volume, set_ms FROM pending_volume WHERE device_id = ?", id, old},
		{"UPDATE OR IGNORE commands SET device_id = ? WHERE device_id = ?", id, old},
		{"UPDATE takeover_runs SET device_id = ? WHERE device_id = ?", id, old},
	}); err != nil {
		return err
	}
	if err := replacePushSpeaker(ctx, tx, old, id); err != nil {
		return err
	}
	return dropDevice(ctx, tx, old, id, now)
}

// MovedDevices maps the ids of speakers that were linked again to the ids they have now. What is
// kept outside the database (the AI settings) follows it.
func (s *Store) MovedDevices(ctx context.Context) (map[string]string, error) {
	rows, err := s.rd.QueryContext(ctx, "SELECT device_id, moved_to FROM removed_devices WHERE moved_to <> ''")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]string{}
	for rows.Next() {
		var from, to string
		if err := rows.Scan(&from, &to); err != nil {
			return nil, err
		}
		out[from] = to
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	for from, to := range out { // linked again more than once
		for n := 0; out[to] != "" && n < len(out); n++ {
			to = out[to]
		}
		out[from] = to
	}
	return out, nil
}
