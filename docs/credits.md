# 致谢

[文档首页](README.md) · [上一篇 · 接口](api.md) · [下一篇 · 贡献](../CONTRIBUTING.md)

下面列出 TrackFerry 参考的开源项目和用途。

| 项目 | 给 TrackFerry 的帮助 |
| --- | --- |
| [xiaomusic](https://github.com/hanxi/xiaomusic) | 读取小爱对话记录 |
| [fnmusic-miot](https://github.com/le5inioo/fnmusic-miot) | 音箱投放与状态回读 |
| [songloft-plugin-miot](https://github.com/songloft-org/songloft-plugin-miot) | 小米登录，按型号投放 |
| [fnos_music_ext](https://github.com/javycoder/fnos_music_ext) | 可播探测与音频流代理 |
| [musicdl](https://github.com/CharlesPikachu/musicdl) | 仅参考接口地址与参数形式，未使用其代码 |

传声用 [shine-mp3](https://github.com/braheezy/shine-mp3) 把录音编码成 MP3。它以 GNU Library General Public License 2.0 授权，未作修改，版本见 [go.mod](../go.mod)；许可证全文随程序提供，在 `/licenses/shine-mp3.txt`，也在仓库的 [web/public/licenses](../web/public/licenses/shine-mp3.txt)。想换成别的版本，改 `go.mod` 后重新构建即可。

也感谢构建 TrackFerry 用到的 [Go](https://go.dev)、[React](https://react.dev)、[Vite](https://vite.dev)、[modernc.org/sqlite](https://gitlab.com/cznic/sqlite)、[yaml.v3](https://github.com/go-yaml/yaml) 和 [MiSans](https://hyperos.mi.com/font/zh/)。
