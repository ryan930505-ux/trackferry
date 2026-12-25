//! 离线文件夹目录树。目录标识与服务端保持一致，续播按曲目 ID 定位。

use std::cmp::Ordering;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::RwLock;

use ring::digest::{digest, SHA1_FOR_LEGACY_USE_ONLY};

use crate::models::{FolderBreadcrumb, FolderDetailView, FolderNode, FolderTreeView, Track};

pub const FOLDER_ROOT_ALL: &str = "fld:all";

/// 计算与 Go 后端完全一致的目录标识。
pub fn folder_id(source: &str, rel_dir: &str) -> String {
    if source.is_empty() && rel_dir.is_empty() {
        return FOLDER_ROOT_ALL.to_owned();
    }
    if rel_dir.is_empty() {
        return format!("fld:{source}:root");
    }
    let mut input = Vec::with_capacity(source.len() + 1 + rel_dir.len());
    input.extend_from_slice(source.as_bytes());
    input.push(0);
    input.extend_from_slice(rel_dir.as_bytes());
    let sum = digest(&SHA1_FOR_LEGACY_USE_ONLY, &input);
    let mut hex = String::with_capacity(12);
    for b in &sum.as_ref()[..6] {
        use std::fmt::Write;
        let _ = write!(&mut hex, "{b:02x}");
    }
    format!("fld:{source}:{hex}")
}

fn default_source_name(kind: &str) -> &str {
    match kind {
        "files" => "音乐文件夹",
        "feiniu" => "飞牛音乐",
        "navidrome" => "Navidrome",
        "jellyfin" => "Jellyfin",
        "emby" => "Emby",
        other => other,
    }
}

fn clean_rel_path(raw: &str) -> Option<(Vec<String>, String)> {
    if raw.trim().is_empty() {
        return None;
    }
    let normalized = raw.replace('\\', "/");
    let mut segs = Vec::new();
    for part in normalized.split('/') {
        let p = part;
        if p.is_empty() || p == "." {
            continue;
        }
        if p.trim() == ".." {
            return None;
        }
        segs.push(p.to_owned());
    }
    let file_name = segs.pop()?;
    Some((segs, file_name))
}

/// U+4E00–U+9FFF 的拼音序（音节序×8+声调，0 为无读音），由 scripts/gen-han-order.py 生成。
static HAN_ORDER: &[u8] = include_bytes!("han_order.bin");
/// 服务端排序里标点之间的先后（CLDR），其余标点排在这些之后、按码位。
const SYMBOL_ORDER: &str = " _-,;:!?.'\"()[]{}@*/\\&#%`^+<=>|~$";

/// 一个字在排序里的位置。变体的先后就是大类的先后：符号 < 数字 < 拉丁字母 < 韩文 < 假名 < 汉字 < 其他。
#[derive(PartialEq, Eq, PartialOrd, Ord)]
enum SortElem<'a> {
    Symbol(u32),
    /// 去掉前导零后的位数和数字本身：按数值比
    Number(usize, &'a str),
    Latin(char),
    Hangul(char),
    Kana(char),
    /// 拼音序（音节、声调），同音按码位（大致是部首笔画序）
    Han(u16, char),
    Other(char),
}

fn fold_latin(c: char) -> Option<char> {
    let base = match c {
        'À'..='Å' | 'à'..='å' | 'Ā' | 'ā' => 'a',
        'Ç' | 'ç' => 'c',
        'È'..='Ë' | 'è'..='ë' | 'Ē' | 'ē' => 'e',
        'Ì'..='Ï' | 'ì'..='ï' | 'Ī' | 'ī' => 'i',
        'Ñ' | 'ñ' => 'n',
        'Ò'..='Ö' | 'Ø' | 'ò'..='ö' | 'ø' | 'Ō' | 'ō' => 'o',
        'Ù'..='Ü' | 'ù'..='ü' | 'Ū' | 'ū' => 'u',
        'Ý' | 'ý' | 'ÿ' => 'y',
        c if c.is_ascii_alphabetic() => c.to_ascii_lowercase(),
        _ => return None,
    };
    Some(base)
}

fn sort_elems(s: &str) -> Vec<SortElem<'_>> {
    let mut out = Vec::with_capacity(s.len());
    let mut it = s.char_indices().peekable();
    while let Some((i, c)) = it.next() {
        let elem = if c.is_ascii_digit() {
            let mut end = i + 1;
            while let Some(&(j, d)) = it.peek() {
                if !d.is_ascii_digit() {
                    break;
                }
                end = j + 1;
                it.next();
            }
            let digits = s[i..end].trim_start_matches('0');
            SortElem::Number(digits.len(), digits)
        } else if let Some(l) = fold_latin(c) {
            SortElem::Latin(l)
        } else if let Some(r) = SYMBOL_ORDER.chars().position(|x| x == c) {
            SortElem::Symbol(r as u32)
        } else {
            let cp = c as u32;
            match cp {
                0x4E00..=0x9FFF => {
                    let at = (cp - 0x4E00) as usize * 2;
                    let v = u16::from_le_bytes([HAN_ORDER[at], HAN_ORDER[at + 1]]);
                    SortElem::Han(if v == 0 { u16::MAX } else { v }, c)
                }
                0x3400..=0x4DBF | 0x20000..=0x3134F | 0xF900..=0xFAFF => SortElem::Han(u16::MAX, c),
                0x30FC => SortElem::Symbol(0x10000 + cp),
                0x3040..=0x30FF => SortElem::Kana(c),
                0x1100..=0x11FF | 0x3130..=0x318F | 0xAC00..=0xD7AF => SortElem::Hangul(c),
                _ if c.is_whitespace() || c.is_ascii_punctuation() || (!c.is_alphanumeric()) => {
                    SortElem::Symbol(0x10000 + cp)
                }
                _ => SortElem::Other(c),
            }
        };
        out.push(elem);
    }
    out
}

/// 目录和文件名的排序，与服务端（中文排序规则、忽略大小写、数字按数值）尽量一致：
/// 符号在前，数字按数值（`第2章` < `第10章`），英文不分大小写和重音，汉字按拼音；
/// 比不出先后时按原始字节，保证全序。
pub fn natural_cmp(a: &str, b: &str) -> Ordering {
    sort_elems(a).cmp(&sort_elems(b)).then_with(|| a.cmp(b))
}

#[derive(Clone)]
struct FolderEntry {
    track_idx: usize,
    file_name: String,
}

struct NodeData {
    node: FolderNode,
    children: Vec<String>,
    direct: Vec<FolderEntry>,
    seen_tracks: HashSet<usize>,
}

pub struct FolderTree {
    pub available: bool,
    pub root_id: String,
    pub multi_source: bool,
    nodes: HashMap<String, NodeData>,
    order: Vec<String>,
    tracks: Vec<Track>,
    favorites: RwLock<HashMap<String, bool>>,
}

impl FolderTree {
    pub fn build(tracks: Vec<Track>) -> Self {
        let mut tree = Self {
            available: false,
            root_id: String::new(),
            multi_source: false,
            nodes: HashMap::new(),
            order: Vec::new(),
            tracks,
            favorites: RwLock::new(HashMap::new()),
        };
        if tree.tracks.is_empty() {
            return tree;
        }

        struct RawRef {
            track_idx: usize,
            source: String,
            dirs: Vec<String>,
            file_name: String,
        }

        let mut source_order: Vec<String> = Vec::new();
        let mut seen_source: HashSet<String> = HashSet::new();
        let mut by_source: BTreeMap<String, Vec<RawRef>> = BTreeMap::new();

        for (idx, t) in tree.tracks.iter().enumerate() {
            let mut push_ref = |src: &str, rel: &str| {
                if src.is_empty() || rel.is_empty() {
                    return;
                }
                if let Some((dirs, file_name)) = clean_rel_path(rel) {
                    if seen_source.insert(src.to_owned()) {
                        source_order.push(src.to_owned());
                    }
                    by_source.entry(src.to_owned()).or_default().push(RawRef {
                        track_idx: idx,
                        source: src.to_owned(),
                        dirs,
                        file_name,
                    });
                }
            };
            push_ref(&t.source_kind, &t.folder_rel);
            for alt in &t.alt_folders {
                push_ref(&alt.source_kind, &alt.folder_rel);
            }
        }

        let active_sources: Vec<String> = source_order
            .into_iter()
            .filter(|s| by_source.get(s).is_some_and(|v| !v.is_empty()))
            .collect();
        if active_sources.is_empty() {
            return tree;
        }

        tree.available = true;
        tree.multi_source = active_sources.len() > 1;
        if tree.multi_source {
            tree.root_id = FOLDER_ROOT_ALL.to_owned();
            tree.nodes.insert(
                FOLDER_ROOT_ALL.to_owned(),
                NodeData {
                    node: FolderNode {
                        id: FOLDER_ROOT_ALL.to_owned(),
                        name: "全部曲库".to_owned(),
                        ..Default::default()
                    },
                    children: Vec::new(),
                    direct: Vec::new(),
                    seen_tracks: HashSet::new(),
                },
            );
        } else {
            tree.root_id = folder_id(&active_sources[0], "");
        }

        let ensure_node = |nodes: &mut HashMap<String, NodeData>,
                           id: String,
                           parent_id: String,
                           name: String,
                           source: String,
                           source_name: String,
                           rel_path: String| {
            if nodes.contains_key(&id) {
                return;
            }
            nodes.insert(
                id.clone(),
                NodeData {
                    node: FolderNode {
                        id: id.clone(),
                        parent_id: parent_id.clone(),
                        name,
                        source,
                        source_name,
                        rel_path,
                        ..Default::default()
                    },
                    children: Vec::new(),
                    direct: Vec::new(),
                    seen_tracks: HashSet::new(),
                },
            );
            if !parent_id.is_empty() {
                if let Some(parent) = nodes.get_mut(&parent_id) {
                    parent.children.push(id);
                }
            }
        };

        for src in &active_sources {
            let src_name = default_source_name(src).to_owned();
            let root_id = folder_id(src, "");
            let parent_of_root = if tree.multi_source {
                FOLDER_ROOT_ALL.to_owned()
            } else {
                String::new()
            };
            ensure_node(
                &mut tree.nodes,
                root_id.clone(),
                parent_of_root,
                src_name.clone(),
                src.clone(),
                src_name.clone(),
                String::new(),
            );

            if let Some(items) = by_source.get(src) {
                for item in items {
                    let mut cur_id = root_id.clone();
                    let mut built: Vec<&str> = Vec::new();
                    for seg in &item.dirs {
                        built.push(seg.as_str());
                        let rel = built.join("/");
                        let next_id = folder_id(&item.source, &rel);
                        ensure_node(
                            &mut tree.nodes,
                            next_id.clone(),
                            cur_id,
                            seg.clone(),
                            item.source.clone(),
                            src_name.clone(),
                            rel,
                        );
                        cur_id = next_id;
                    }
                    if let Some(folder) = tree.nodes.get_mut(&cur_id) {
                        if folder.seen_tracks.insert(item.track_idx) {
                            folder.direct.push(FolderEntry {
                                track_idx: item.track_idx,
                                file_name: item.file_name.clone(),
                            });
                        }
                    }
                }
            }
        }

        let root_id = tree.root_id.clone();
        tree.finalize(&root_id);
        tree.walk_preorder(&root_id);
        tree.count_totals();
        tree
    }

    /// 子树曲目数，同一首歌在几个目录里（多个来源各一份）也只算一次。不逐层合并集合
    /// （那是 曲目数×深度）：按前序看同一首歌相邻的两次出现，在两处的最近公共祖先上减一，
    /// 再自底向上求和。与服务端同法。
    fn count_totals(&mut self) {
        let mut depth: HashMap<String, usize> = HashMap::with_capacity(self.order.len());
        for id in &self.order {
            let parent = &self.nodes[id].node.parent_id;
            let d = depth.get(parent).map_or(0, |d| d + 1);
            depth.insert(id.clone(), d);
        }
        let parent_of = |id: &str| self.nodes[id].node.parent_id.clone();
        let lca = |a: &str, b: &str| -> String {
            let (mut a, mut b) = (a.to_owned(), b.to_owned());
            while depth[&a] > depth[&b] {
                a = parent_of(&a);
            }
            while depth[&b] > depth[&a] {
                b = parent_of(&b);
            }
            while a != b {
                a = parent_of(&a);
                b = parent_of(&b);
            }
            a
        };
        let mut at: Vec<Option<&str>> = vec![None; self.tracks.len()];
        let mut extra: HashMap<String, usize> = HashMap::new();
        for id in &self.order {
            for e in &self.nodes[id].direct {
                if let Some(prev) = at[e.track_idx] {
                    *extra.entry(lca(prev, id)).or_default() += 1;
                }
                at[e.track_idx] = Some(id.as_str());
            }
        }
        for i in (0..self.order.len()).rev() {
            let id = &self.order[i];
            let n = &self.nodes[id];
            let mut total = n.direct.len();
            for cid in &n.children {
                total += self.nodes[cid].node.total_tracks;
            }
            total -= extra.get(id).copied().unwrap_or(0); // 先加子目录再减：公共祖先自己可能没有直属曲目
            let id = id.clone();
            if let Some(n) = self.nodes.get_mut(&id) {
                n.node.total_tracks = total;
            }
        }
    }

    fn finalize(&mut self, id: &str) {
        let mut children = self
            .nodes
            .get(id)
            .map(|n| n.children.clone())
            .unwrap_or_default();
        if id != FOLDER_ROOT_ALL {
            children.sort_by(|a, b| {
                let na = &self.nodes[a].node;
                let nb = &self.nodes[b].node;
                natural_cmp(&na.name, &nb.name).then_with(|| na.id.cmp(&nb.id))
            });
            if let Some(n) = self.nodes.get_mut(id) {
                n.children = children.clone();
            }
        }

        if let Some(n) = self.nodes.get_mut(id) {
            sort_entries(&self.tracks, &mut n.direct, "source");
        }

        let mut cover = String::new();
        let mut previews: Vec<String> = Vec::new();
        let mut seen_cover: HashSet<String> = HashSet::new();
        let mut added_ms: i64 = 0;

        let mut add_preview = |c: &str| {
            if c.is_empty() || previews.len() >= 4 {
                return;
            }
            if seen_cover.insert(c.to_owned()) {
                previews.push(c.to_owned());
            }
        };

        if let Some(n) = self.nodes.get(id) {
            for e in &n.direct {
                let t = &self.tracks[e.track_idx];
                if t.added_ms > added_ms {
                    added_ms = t.added_ms;
                }
                if let Some(c) = t.cover_url.as_deref() {
                    if cover.is_empty() && !c.is_empty() {
                        cover = c.to_owned();
                    }
                    add_preview(c);
                }
            }
        }

        for cid in &children {
            self.finalize(cid);
            let cn = &self.nodes[cid].node;
            if cn.added_ms > added_ms {
                added_ms = cn.added_ms;
            }
            if cover.is_empty() && !cn.cover.is_empty() {
                cover = cn.cover.clone();
            }
            add_preview(&cn.cover);
            for pc in &cn.preview_covers {
                add_preview(pc);
            }
        }

        if let Some(n) = self.nodes.get_mut(id) {
            n.node.direct_tracks = n.direct.len();
            n.node.child_count = n.children.len();
            n.node.added_ms = added_ms;
            n.node.cover = cover;
            n.node.preview_covers = previews;
        }
    }

    fn walk_preorder(&mut self, id: &str) {
        self.order.push(id.to_owned());
        let children = self
            .nodes
            .get(id)
            .map(|n| n.children.clone())
            .unwrap_or_default();
        for cid in children {
            self.walk_preorder(&cid);
        }
    }

    // Favorite changes do not affect the directory structure or sort order.
    pub fn set_favorite(&self, id: String, enabled: bool) {
        self.favorites
            .write()
            .unwrap_or_else(|e| e.into_inner())
            .insert(id, enabled);
    }

    fn track(&self, index: usize) -> Track {
        let mut t = self.tracks[index].clone();
        if let Some(enabled) = self
            .favorites
            .read()
            .unwrap_or_else(|e| e.into_inner())
            .get(&t.id)
        {
            t.is_favorite = *enabled;
        }
        t
    }

    pub fn tree_view(&self) -> FolderTreeView {
        FolderTreeView {
            enabled: true,
            available: self.available,
            root_id: self.root_id.clone(),
            multi_source: self.multi_source,
            nodes: self
                .order
                .iter()
                .filter_map(|id| {
                    self.nodes.get(id).map(|n| FolderNode {
                        // 和服务端一样：封面只随目录详情给出，整棵树保持轻量。
                        cover: String::new(),
                        preview_covers: Vec::new(),
                        ..n.node.clone()
                    })
                })
                .collect(),
            missing_sources: Vec::new(),
        }
    }

    pub fn ancestors(&self, id: &str) -> Vec<FolderBreadcrumb> {
        let mut cur = if id.is_empty() || id == "root" {
            self.root_id.as_str()
        } else {
            id
        };
        let mut out = Vec::new();
        while !cur.is_empty() {
            let Some(n) = self.nodes.get(cur) else {
                break;
            };
            out.push(FolderBreadcrumb {
                id: n.node.id.clone(),
                name: n.node.name.clone(),
            });
            cur = n.node.parent_id.as_str();
        }
        out.reverse();
        out
    }

    pub fn detail(&self, id: &str, child_sort: &str, track_sort: &str) -> Option<FolderDetailView> {
        if !self.available {
            return None;
        }
        let target = if id.is_empty() || id == "root" {
            self.root_id.as_str()
        } else {
            id
        };
        let n = self.nodes.get(target)?;
        let mut children: Vec<FolderNode> = n
            .children
            .iter()
            .filter_map(|cid| self.nodes.get(cid).map(|c| c.node.clone()))
            .collect();
        if target != FOLDER_ROOT_ALL {
            match child_sort {
                "added" => children.sort_by(|a, b| b.added_ms.cmp(&a.added_ms)),
                "tracks" => children.sort_by(|a, b| b.total_tracks.cmp(&a.total_tracks)),
                _ => {}
            }
        }
        let mut entries = n.direct.clone();
        if !track_sort.is_empty() && track_sort != "source" {
            sort_entries(&self.tracks, &mut entries, track_sort);
        }
        let tracks = entries.iter().map(|e| self.track(e.track_idx)).collect();
        let list_id = format!("libfolder:{}", n.node.id);
        // 纯分类目录（本层没有歌）默认连子目录一起放，进度也记在那个范围上，同服务端。
        let playback_id = if n.node.direct_tracks == 0 {
            format!("{list_id}:recursive")
        } else {
            list_id.clone()
        };
        Some(FolderDetailView {
            folder: n.node.clone(),
            breadcrumbs: self.ancestors(target),
            children,
            tracks,
            list_id,
            playback_id,
            ..Default::default()
        })
    }

    pub fn tracks_in(&self, id: &str, recursive: bool, track_sort: &str) -> Option<Vec<Track>> {
        if !self.available {
            return None;
        }
        let target = if id.is_empty() || id == "root" {
            self.root_id.as_str()
        } else {
            id
        };
        let node = self.nodes.get(target)?;
        let effective_recursive =
            recursive || (node.node.direct_tracks == 0 && node.node.total_tracks > 0);
        let mut out = Vec::new();
        let mut seen: HashSet<String> = HashSet::new();
        self.collect_tracks(target, effective_recursive, track_sort, &mut seen, &mut out);
        Some(out)
    }

    fn collect_tracks(
        &self,
        id: &str,
        recursive: bool,
        track_sort: &str,
        seen: &mut HashSet<String>,
        out: &mut Vec<Track>,
    ) {
        let Some(n) = self.nodes.get(id) else {
            return;
        };
        let mut entries = n.direct.clone();
        if !track_sort.is_empty() && track_sort != "source" {
            sort_entries(&self.tracks, &mut entries, track_sort);
        }
        for e in entries {
            let t = &self.tracks[e.track_idx];
            if seen.insert(t.id.clone()) {
                out.push(self.track(e.track_idx));
            }
        }
        if !recursive {
            return;
        }
        for cid in &n.children {
            self.collect_tracks(cid, true, track_sort, seen, out);
        }
    }
}

fn sort_entries(tracks: &[Track], entries: &mut [FolderEntry], mode: &str) {
    if entries.len() <= 1 {
        return;
    }
    match mode {
        "title" => entries.sort_by(|a, b| {
            let ta = &tracks[a.track_idx];
            let tb = &tracks[b.track_idx];
            natural_cmp(&ta.title, &tb.title)
                .then_with(|| natural_cmp(&a.file_name, &b.file_name))
                .then_with(|| ta.id.cmp(&tb.id))
        }),
        "added" => entries.sort_by(|a, b| {
            let ta = &tracks[a.track_idx];
            let tb = &tracks[b.track_idx];
            tb.added_ms
                .cmp(&ta.added_ms)
                .then_with(|| tb.id.cmp(&ta.id))
        }),
        _ => {
            let mut same_album = true;
            let mut album_id = "";
            for e in entries.iter() {
                let t = &tracks[e.track_idx];
                if t.track_number == 0 || t.album_id.is_empty() {
                    same_album = false;
                    break;
                }
                if album_id.is_empty() {
                    album_id = &t.album_id;
                } else if album_id != t.album_id {
                    same_album = false;
                    break;
                }
            }
            if same_album && !album_id.is_empty() {
                entries.sort_by(|a, b| {
                    let ta = &tracks[a.track_idx];
                    let tb = &tracks[b.track_idx];
                    ta.disc_number
                        .cmp(&tb.disc_number)
                        .then_with(|| ta.track_number.cmp(&tb.track_number))
                        .then_with(|| natural_cmp(&a.file_name, &b.file_name))
                        .then_with(|| ta.id.cmp(&tb.id))
                });
            } else {
                entries.sort_by(|a, b| {
                    let ta = &tracks[a.track_idx];
                    let tb = &tracks[b.track_idx];
                    natural_cmp(&a.file_name, &b.file_name)
                        .then_with(|| natural_cmp(&ta.title, &tb.title))
                        .then_with(|| ta.id.cmp(&tb.id))
                });
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::TrackFolderRef;

    #[test]
    fn significant_spaces_survive_directory_parsing() {
        let (dirs, _) = clean_rel_path("Show /chapter.mp3").unwrap();
        assert_eq!(dirs, ["Show "]);
        assert_ne!(folder_id("files", "Show "), folder_id("files", "Show"));
        assert!(clean_rel_path(".. /a.mp3").is_none());
    }

    // 顺序取自服务端（Go 中文排序规则）的实际输出。
    #[test]
    fn natural_cmp_follows_the_server_order() {
        for want in [
            vec![
                "_x",
                "(y)",
                "1",
                "9",
                "10",
                "A",
                "a",
                "abc 2",
                "abc 10",
                "ai",
                "an",
                "Ångström",
                "b",
                "Zebra",
                "zebra",
                "한",
                "あ",
                "阿",
                "爱",
                "安",
                "第2章",
                "第10章",
                "第二",
                "第一",
                "银河",
                "中",
            ],
            vec!["妈", "麻", "马", "骂"],
            vec!["a001", "a01", "a1", "a2"],
            vec!["中", "中 ", "中1", "中a", "中国"],
            vec!["卢", "鹿", "驴", "吕", "绿", "乱", "论"],
        ] {
            let mut got = want.clone();
            got.reverse();
            got.sort_by(|a, b| natural_cmp(a, b));
            assert_eq!(got, want);
        }
    }

    #[test]
    fn offline_detail_and_tree_have_the_server_shape() {
        let mut t = Track::default();
        t.id = "1".into();
        t.title = "晴天".into();
        t.source_kind = "files".into();
        t.folder_rel = "流行/周杰伦/晴天.mp3".into();
        t.cover_url = Some("/cover/1".into());
        let tree = FolderTree::build(vec![t]);
        let view = serde_json::to_value(tree.tree_view()).unwrap();
        assert_eq!(view["enabled"], true);
        assert!(view["missing_sources"].as_array().unwrap().is_empty());
        assert!(view["nodes"]
            .as_array()
            .unwrap()
            .iter()
            .all(|n| n.get("cover").is_none()));
        let root = tree.detail("", "", "").unwrap();
        assert!(
            root.playback_id.ends_with(":recursive")
                && root.list_id == format!("libfolder:{}", root.folder.id)
        );
        let detail = serde_json::to_value(&root).unwrap();
        for key in [
            "listening",
            "random_excluded",
            "resume",
            "inherited_random_excluded_from",
        ] {
            assert!(detail.get(key).is_some(), "{key}");
        }
    }

    #[test]
    fn folder_id_matches_go_sha1_format() {
        assert_eq!(folder_id("", ""), FOLDER_ROOT_ALL);
        assert_eq!(folder_id("feiniu", ""), "fld:feiniu:root");
        let id = folder_id("files", "流行");
        assert!(id.starts_with("fld:files:"));
        assert_eq!(id.len(), "fld:files:".len() + 12);
    }

    #[test]
    fn tree_builds_single_and_multi_source_and_natural_sorts() {
        let t1 = Track {
            id: "1".into(),
            title: "第十章".into(),
            source_kind: "feiniu".into(),
            folder_rel: "有声书/三体/10_第十章.flac".into(),
            cover_url: Some("c1".into()),
            ..Default::default()
        };
        let t2 = Track {
            id: "2".into(),
            title: "第二章".into(),
            source_kind: "feiniu".into(),
            folder_rel: "有声书/三体/2_第二章.flac".into(),
            cover_url: Some("c2".into()),
            alt_folders: vec![TrackFolderRef {
                source_kind: "files".into(),
                folder_rel: "备份/2_第二章.flac".into(),
            }],
            ..Default::default()
        };
        let tree = FolderTree::build(vec![t1, t2]);
        assert!(tree.available);
        assert!(tree.multi_source);
        assert_eq!(tree.root_id, FOLDER_ROOT_ALL);
        let detail = tree
            .detail(&folder_id("feiniu", "有声书/三体"), "", "")
            .unwrap();
        assert_eq!(detail.tracks.len(), 2);
        assert_eq!(detail.tracks[0].title, "第二章");
        assert_eq!(detail.tracks[1].title, "第十章");

        // 纯分类目录自动递归
        let rec = tree
            .tracks_in(&folder_id("feiniu", "有声书"), false, "")
            .unwrap();
        assert_eq!(rec.len(), 2);
        assert_eq!(rec[0].id, "2");
    }
}
