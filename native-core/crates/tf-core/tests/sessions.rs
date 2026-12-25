//! 和 `internal/playlist` 共用的播放列表用例，跑安卓、Windows 现在用的队列。
//! 和用例不同的，要恰好是 `known.native` 写的那些。

use std::ffi::{c_void, CStr, CString};

use serde_json::{json, Value};
use tf_core::ffi::{
    tf_client_queue_call, tf_client_queue_close, tf_client_queue_open, tf_core_free_string,
};

const CASES: &str = include_str!("../../../testdata/sessions.json");

struct Player {
    queue: *mut c_void,
    names: Vec<String>,
    at: usize,
    mode: String,
}

impl Drop for Player {
    fn drop(&mut self) {
        unsafe { tf_client_queue_close(self.queue) }
    }
}

impl Player {
    fn call(&self, command: Value) -> Value {
        let command = CString::new(command.to_string()).unwrap();
        let raw = unsafe {
            let out = tf_client_queue_call(self.queue, command.as_ptr());
            let text = CStr::from_ptr(out).to_str().unwrap().to_owned();
            tf_core_free_string(out);
            text
        };
        let reply: Value = serde_json::from_str(&raw).unwrap();
        assert_eq!(reply["ok"], true, "{raw}");
        reply["data"].clone()
    }

    /// 队列只回新的次序，歌由各端照着排，和安卓的 `applyOrder` 一样。
    fn settle(&mut self, change: &Value) -> i64 {
        if let Some(order) = change["order"].as_array() {
            self.names = order
                .iter()
                .map(|k| self.names[k.as_u64().unwrap() as usize].clone())
                .collect();
        }
        self.at = change["current"].as_i64().unwrap() as usize;
        change["position"].as_i64().unwrap()
    }

    fn start(case: &Value) -> Self {
        let words = |v: &Value| -> Vec<String> {
            v.as_str().unwrap().split(' ').map(str::to_owned).collect()
        };
        let names = words(&case["start"]["songs"]);
        let at = names
            .iter()
            .position(|n| Some(n.as_str()) == case["start"]["at"].as_str());
        let mut player = Self {
            queue: tf_client_queue_open(),
            names,
            at: at.unwrap_or(0),
            mode: String::new(),
        };
        player.call(json!({"op": "reset", "ids": player.names, "index": player.at, "seed": 7}));
        player.set_mode(case["start"]["mode"].as_str().unwrap());
        player
    }

    fn set_mode(&mut self, mode: &str) {
        self.mode = mode.to_owned();
        if mode != "one" {
            let change = self.call(json!({"op": "arrange", "shuffle": mode == "shuffle"}));
            self.settle(&change);
        }
    }

    fn navigate(&mut self, previous: bool, ended: bool) -> &'static str {
        let mode = ["order", "shuffle", "one", "loop"]
            .iter()
            .position(|m| *m == self.mode);
        let change = self.call(json!({"op": "navigate", "previous": previous, "mode": mode, "flags": i32::from(!ended)}));
        let was = self.names[self.at].clone();
        let to = self.settle(&change);
        if to < 0 {
            return "stop";
        }
        let change = self.call(json!({"op": "select", "index": to}));
        self.settle(&change);
        if self.names[self.at] == was {
            "restart"
        } else {
            "play"
        }
    }

    fn step(&mut self, step: &Value) -> &'static str {
        let find = |names: &[String], key: &str| names.iter().position(|n| step[key] == n.as_str());
        match step["op"].as_str().unwrap() {
            "next" => return self.navigate(false, step["ended"] == true),
            "previous" => return self.navigate(true, false),
            "mode" => self.set_mode(step["mode"].as_str().unwrap()),
            op @ ("play_next" | "append") => {
                // 安卓的传法：列表里已有就不再加
                let song = step["songs"].as_str().unwrap();
                let change = self.call(
                    json!({"op": "insert", "id": song, "next": op == "play_next", "unique": true}),
                );
                let to = self.settle(&change);
                if to < 0 {
                    return "refused";
                }
                self.names.insert(to as usize, song.to_owned());
            }
            "remove" => {
                let from = find(&self.names, "song").unwrap();
                let playing = from == self.at;
                let change = self.call(json!({"op": "remove", "index": from, "keep_one": true}));
                self.names.remove(from);
                self.settle(&change);
                if playing {
                    return if self.mode == "order" && from == self.names.len() {
                        "stop"
                    } else {
                        "play"
                    };
                }
            }
            "move" => {
                let from = find(&self.names, "song").unwrap();
                let behind = find(&self.names, "behind");
                let to = behind.map_or(0, |b| if b < from { b + 1 } else { b });
                let change = self.call(json!({"op": "move", "from": from, "to": to}));
                let song = self.names.remove(from);
                self.names.insert(to, song);
                self.settle(&change);
            }
            _ => return "unsupported",
        }
        "keep"
    }

    fn diff(&self, want: &Value, did: &str, heard: &[String]) -> Option<String> {
        let sorted = |words: &[String]| {
            let mut words = words.to_vec();
            words.sort();
            words.join(" ")
        };
        let at = self.names[self.at].as_str();
        let order = self.names.join(" ");
        let checks = [
            ("do", did.to_owned()),
            ("at", at.to_owned()),
            ("order", order.clone()),
            ("songs", sorted(&self.names)),
            ("heard", sorted(heard)),
        ];
        if did == "unsupported" {
            return Some("没有这个操作".to_owned());
        }
        if want["first"] == true && self.at != 0 {
            return Some(format!("当前 {at} 该排第一，顺序是 {order}"));
        }
        if want["not_at"] == at {
            return Some(format!("当前不该是 {at}"));
        }
        checks.into_iter().find_map(|(key, got)| {
            let want = want[key].as_str()?;
            (want != got).then(|| format!("{key} 要 {want}，得到 {got}"))
        })
    }

    fn play(case: &Value) -> Option<String> {
        let mut player = Self::start(case);
        if let Some(found) = player.diff(&case["want"], "keep", &[]) {
            return Some(format!("开始：{found}"));
        }
        for step in case["steps"].as_array().unwrap() {
            let mut heard = vec![player.names[player.at].clone()];
            let mut did = "keep";
            if step["op"] == "hear" {
                for _ in 0..step["count"].as_u64().unwrap() {
                    player.navigate(false, true);
                    heard.push(player.names[player.at].clone());
                }
            } else {
                did = player.step(step);
            }
            if let Some(found) = player.diff(&step["want"], did, &heard) {
                return Some(format!("{}：{found}", step["op"]));
            }
        }
        None
    }
}

#[test]
fn client_queue_differs_from_the_shared_cases_only_where_known() {
    let file: Value = serde_json::from_str(CASES).unwrap();
    let mut wrong = Vec::new();
    for case in file["cases"].as_array().unwrap() {
        if case["core"] == true {
            continue;
        }
        let found = Player::play(case);
        let known = case["known"]["native"].as_str();
        if found.is_some() != known.is_some() {
            wrong.push(format!("{}：实际 {found:?}，known {known:?}", case["name"]));
        }
    }
    assert!(wrong.is_empty(), "{}", wrong.join("\n"));
}
