package main

import (
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

// The fnOS settings once wrote an empty music folder whenever any other setting was saved,
// and the start after it took that as a new folder and dropped the one set on the page.
func TestDeployMusicDirKeepsThePageFolder(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	page := func() string { v, _ := st.Setting(ctx, library.SettingFolderDir); return v }

	deployMusicDir(ctx, st, "/vol1/1000/Music") // set in the fnOS wizard
	_ = st.SetSetting(ctx, library.SettingFolderDir, "/vol1/1000/Other")
	deployMusicDir(ctx, st, "/vol1/1000/Music") // restarted, nothing changed
	deployMusicDir(ctx, st, "")                 // cache or IPv6 changed, folder unreadable or not given
	deployMusicDir(ctx, st, "/vol1/1000/Music")
	if page() != "/vol1/1000/Other" {
		t.Fatalf("page folder dropped: %q", page())
	}
	deployMusicDir(ctx, st, "/vol1/1000/New") // a new folder chosen in the fnOS settings wins
	if page() != "" {
		t.Fatalf("page folder still overrides the new one: %q", page())
	}
}

func TestFnosMVDirWizardScripts(t *testing.T) {
	t.Parallel()
	fnosDir, err := filepath.Abs(filepath.Join("..", "..", "fnos-app"))
	if err != nil {
		t.Fatal(err)
	}
	// 核对安装与设置向导的 JSON 及校验规则。
	for _, name := range []string{"install", "config"} {
		raw, err := os.ReadFile(filepath.Join(fnosDir, "wizard", name))
		if err != nil {
			t.Fatal(err)
		}
		var steps []struct {
			Items []struct {
				Field     string `json:"field"`
				InitValue string `json:"initValue"`
				Rules     []struct {
					Pattern string `json:"pattern"`
				} `json:"rules"`
			} `json:"items"`
		}
		if err := json.Unmarshal(raw, &steps); err != nil {
			t.Fatalf("wizard/%s 不是合法 JSON: %v", name, err)
		}
		var musicPat, mvPat, mvModeInit string
		for _, s := range steps {
			for _, it := range s.Items {
				switch it.Field {
				case "wizard_music_dir":
					if len(it.Rules) > 0 {
						musicPat = it.Rules[0].Pattern
					}
				case "wizard_mv_dir":
					if len(it.Rules) > 0 {
						mvPat = it.Rules[0].Pattern
					}
				case "wizard_mv_mode":
					mvModeInit = it.InitValue
				}
			}
		}
		if musicPat == "" || mvPat != musicPat {
			t.Fatalf("wizard/%s 校验规则不一致：music=%q mv=%q", name, musicPat, mvPat)
		}
		if name == "config" && mvModeInit != "keep" {
			t.Fatalf("wizard/config 的 wizard_mv_mode 默认值应为 keep，实为 %q", mvModeInit)
		}
	}

	runScript := func(script string, extraEnv ...string) {
		t.Helper()
		cmd := exec.Command("bash", filepath.Join(fnosDir, "cmd", script))
		cmd.Env = append(os.Environ(), extraEnv...)
		if out, err := cmd.CombinedOutput(); err != nil {
			t.Fatalf("%s 失败: %v\n%s", script, err, out)
		}
	}
	readTrim := func(p string) string {
		b, _ := os.ReadFile(p)
		return strings.TrimSpace(string(b))
	}

	dest := t.TempDir()
	if err := os.MkdirAll(filepath.Join(dest, "server"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dest, "server", "trackferry-amd64"), []byte("#!/bin/sh\n"), 0o755); err != nil {
		t.Fatal(err)
	}

	// 老用户没有 mv_dir 文件：只改其他设置时保持为空，不产生意外目录。
	oldVar := t.TempDir()
	runScript("config_callback", "TRIM_APPDEST="+dest, "TRIM_PKGVAR="+oldVar, "TRIM_SYS_ARCH=x86_64", "wizard_ipv6=false")
	if got := readTrim(filepath.Join(oldVar, "mv_dir")); got != "" {
		t.Fatalf("老用户改其他设置后 mv_dir 不应有值: %q", got)
	}

	// 安装填了生效，改其他设置默认保持不清空，选 set/clear 按预期更新。
	pkgVar := t.TempDir()
	baseEnv := []string{"TRIM_APPDEST=" + dest, "TRIM_PKGVAR=" + pkgVar, "TRIM_SYS_ARCH=x86_64"}
	runScript("install_callback", append(baseEnv, "wizard_mv_dir=/vol1/1000/MV")...)
	if got := readTrim(filepath.Join(pkgVar, "mv_dir")); got != "/vol1/1000/MV" {
		t.Fatalf("安装后 mv_dir=%q", got)
	}
	runScript("config_callback", append(baseEnv, "wizard_cache_dir=/vol1/1000/Cache", "wizard_mv_mode=keep")...)
	if got := readTrim(filepath.Join(pkgVar, "mv_dir")); got != "/vol1/1000/MV" {
		t.Fatalf("默认保持时清空了 mv_dir: %q", got)
	}
	runScript("config_callback", append(baseEnv, "wizard_mv_mode=set", "wizard_mv_dir=/vol2/1000/MV2")...)
	if got := readTrim(filepath.Join(pkgVar, "mv_dir")); got != "/vol2/1000/MV2" {
		t.Fatalf("改成新路径未生效: %q", got)
	}
	runScript("config_callback", append(baseEnv, "wizard_mv_mode=clear")...)
	if got := readTrim(filepath.Join(pkgVar, "mv_dir")); got != "" {
		t.Fatalf("清空后 mv_dir=%q", got)
	}
}
