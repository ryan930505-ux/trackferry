package online

import (
	"bytes"
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"math/big"
	"net/http"
	"net/url"
	"strings"
)

// 网易云 web 端的 weapi 加密：参数先用固定 nonce 密钥做一次 AES-128-CBC，
// 再用每次请求随机生成的 16 位密钥做第二次；随机密钥再经教科书 RSA（无填充）
// 加密成 encSecKey。常量与填充顺序取自网页 core.js 的 asrsea(...)。
const (
	neNonceKey = "0CoJUm6Qyw8W8jud"
	neAESIV    = "0102030405060708"
)

// neModulus / neExponent 是网页 core.js 里 RSAKeyPair 的模数与公钥指数。
var (
	neModulus, _ = new(big.Int).SetString("00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7", 16)
	neExponent   = big.NewInt(65537)
	neKeyChars   = []byte("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
)

func nePKCS7Pad(data []byte, block int) []byte {
	pad := block - len(data)%block
	return append(data, bytes.Repeat([]byte{byte(pad)}, pad)...)
}

// neAESEncrypt 用 AES-128-CBC（IV 固定）加密，返回 base64。
func neAESEncrypt(key, plain string) (string, error) {
	block, err := aes.NewCipher([]byte(key))
	if err != nil {
		return "", err
	}
	data := nePKCS7Pad([]byte(plain), block.BlockSize())
	out := make([]byte, len(data))
	cipher.NewCBCEncrypter(block, []byte(neAESIV)).CryptBlocks(out, data)
	return base64.StdEncoding.EncodeToString(out), nil
}

// neRandomKey 生成 16 位随机字母数字密钥。
func neRandomKey() (string, error) {
	buf := make([]byte, 16)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	for i := range buf {
		buf[i] = neKeyChars[int(buf[i])%len(neKeyChars)]
	}
	return string(buf), nil
}

// neSeal 把明文参数封成 weapi 的 params / encSecKey。
func neSeal(payload map[string]string) (params, encSecKey string, err error) {
	secKey, err := neRandomKey()
	if err != nil {
		return "", "", err
	}
	body, err := json.Marshal(payload)
	if err != nil {
		return "", "", err
	}
	first, err := neAESEncrypt(neNonceKey, string(body))
	if err != nil {
		return "", "", err
	}
	params, err = neAESEncrypt(secKey, first)
	if err != nil {
		return "", "", err
	}
	rev := make([]byte, len(secKey))
	for i := range secKey {
		rev[i] = secKey[len(secKey)-1-i]
	}
	m := new(big.Int).SetBytes(rev)
	enc := new(big.Int).Exp(m, neExponent, neModulus)
	encSecKey = fmt.Sprintf("%0256x", enc)
	return params, encSecKey, nil
}

// neWeapiPost 发一个 weapi 加密 POST，返回 Set-Cookie 与解析后的 JSON。
func (n *Netease) neWeapiPost(ctx context.Context, path string, payload map[string]string, cookie string) ([]*http.Cookie, map[string]any, error) {
	base := n.Base
	if base == "" {
		base = "https://music.163.com"
	}
	params, encSecKey, err := neSeal(payload)
	if err != nil {
		return nil, nil, err
	}
	form := url.Values{"params": {params}, "encSecKey": {encSecKey}}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, base+path, strings.NewReader(form.Encode()))
	if err != nil {
		return nil, nil, err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("User-Agent", userAgent)
	req.Header.Set("Referer", "https://music.163.com/")
	if cookie != "" {
		req.Header.Set("Cookie", cookie)
	}
	client := *n.Client
	client.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
	resp, err := client.Do(req)
	if err != nil {
		return nil, nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusTooManyRequests {
		return nil, nil, ErrLimited
	}
	if resp.StatusCode != http.StatusOK {
		return nil, nil, httpError(resp.StatusCode)
	}
	var out map[string]any
	if err := json.NewDecoder(resp.Body).Decode(&out); err != nil {
		return nil, nil, errors.New("网易云返回了看不懂的内容")
	}
	return resp.Cookies(), out, nil
}

// neMsg 取出网易响应里带的人类可读提示（message / msg）。
func neMsg(out map[string]any) string {
	for _, k := range []string{"message", "msg", "messageCode"} {
		if v, ok := out[k].(string); ok && v != "" {
			return v
		}
	}
	return ""
}

// neRefused 把网易原始提示拼进面向用户的拒绝文案，便于定位真实原因。
func neRefused(base string, out map[string]any) refused {
	if m := neMsg(out); m != "" {
		return refused(base + "（网易：" + m + "）")
	}
	return refused(base)
}

// neCookieFromCookies 从登录响应的 Set-Cookie 里挑出 MUSIC_U / __csrf。
func neCookieFromCookies(cookies []*http.Cookie) string {
	var keep []string
	for _, c := range cookies {
		if (c.Name == "MUSIC_U" || c.Name == "__csrf") && c.Value != "" {
			keep = append(keep, c.Name+"="+c.Value)
		}
	}
	return strings.Join(keep, "; ")
}
