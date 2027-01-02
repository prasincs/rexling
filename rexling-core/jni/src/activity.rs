//! Read-only status snapshots. This connection never opens PTY data or takes ownership.
use anyhow::{Context,Result};
use rex_core::{control::{Control,Trace},transport::Endpoint};
use serde_json::{Value,json};
use std::time::Duration;

fn plain(value: &Value,limit: usize)->String {
    value.as_str().unwrap_or("").chars().filter(|c|!c.is_control() && !matches!(*c,'\u{202a}'..='\u{202e}'|'\u{2066}'..='\u{2069}')).take(limit).collect()
}
fn stable_title(value: &str)->String {
    // Animated braille prefixes are redundant beside the sheet's explicit status.
    let mut chars=value.chars();let first=chars.next();
    if first.is_some_and(|c|('\u{2800}'..='\u{28ff}').contains(&c)) && chars.clone().next().is_some_and(char::is_whitespace) {chars.as_str().trim_start().to_owned()} else {value.to_owned()}
}
fn reply_agent(value: &str) -> bool {
    matches!(value.rsplit('/').next().unwrap_or(value), "codex" | "claude" | "claude-code" | "omp" | "oh-my-pi")
}
/// Codex's explicit attention title, not arbitrary task text containing those words.
pub(crate) fn codex_attention_title(title: &str)->bool {
    let Some(rest)=title.strip_prefix('[') else {return false;};
    let Some((marker,rest))=rest.split_once(']') else {return false;};
    !marker.is_empty() && marker.len()<=8 && marker.chars().all(|c|c==' ' || c=='.' || c=='!') &&
        marker.chars().any(|c|c=='.' || c=='!') && rest.trim_start().starts_with("Action Required | ")
}
pub fn records(process: &Value,status: &Value,title: &Value,session: &Value,window: &Value,block: &Value)->Vec<Value> {
    status["records"].as_array().into_iter().flatten().filter_map(|record| {
        let state=record["state"].as_str()?;
        if !matches!(state,"working"|"blocked"|"done"|"error"|"idle") {return None;}
        // Completed/error reports intentionally survive process exit. Live states
        // with a known owner must still belong to the foreground process.
        let owner=&record["owner"];let foreground=&process["foreground"];
        if !matches!(state,"done"|"error") && owner.is_object() &&
            (owner["pid"]!=foreground["pid"] || owner["name"]!=foreground["name"]) {return None;}
        let app=record["effective_app"].as_str().or(record["app"].as_str()).or(owner["name"].as_str()).unwrap_or("");
        let label=plain(&record["title"],256);
        let root=record["id"].as_str().is_none_or(str::is_empty);
        let live=if root && owner["pid"].is_number() && owner["pid"]==foreground["pid"] && owner["name"]==foreground["name"] {super::engine::program_title(process,status,title)} else {String::new()};
        let label=stable_title(&if !live.is_empty() {live} else {label});
        let mut item=json!({"session":session["session_id"],"sessionLabel":plain(&session["label"],256),
            "window":window["window_id"],"windowLabel":plain(&window["label"],256),"windowNumber":window["number"],
            "block":block["block_id"],"blockLabel":plain(&block["label"],256),
            "id":plain(&record["id"],128),"app":app,"owner":plain(&owner["name"],64),"ownerPid":owner["pid"],"reportedTitle":plain(&record["title"],256),
            "title":label,"message":plain(&record["msg"],2048),"state":state,"kind":plain(&record["kind"],32),
            "progress":record["progress"].as_u64().filter(|p|*p<=100),"updatedAt":plain(&record["updated_at"],64)});
        item["canReply"]=json!(root && (state=="done" || (state=="blocked" && record["kind"]=="question"))
            && owner["pid"].as_u64().is_some_and(|pid|pid>0) && owner["pid"]==foreground["pid"]
            && owner["name"]==foreground["name"] && (reply_agent(app) || reply_agent(owner["name"].as_str().unwrap_or(""))));
        let eligible=root && state=="working" && owner["name"]=="codex" && owner["pid"].is_number() &&
            owner["pid"]==foreground["pid"] && owner["name"]==foreground["name"];
        item["codexTitleEligible"]=json!(eligible);
        item["codexTitleAttention"]=json!(eligible && title["owner"]["pid"]==owner["pid"] && title["owner"]["name"]==owner["name"] && codex_attention_title(title["title"].as_str().unwrap_or("")));
        item["attentionKey"]=json!(json!([item["session"],item["block"],item["id"]]).to_string());
        let stamp=json!([item["state"],item["kind"],item["updatedAt"],item["message"],item["ownerPid"]]).to_string();
        let hash=stamp.bytes().fold(0xcbf29ce484222325u64,|h,b|(h^u64::from(b)).wrapping_mul(0x100000001b3));
        item["attentionVersion"]=json!(format!("{hash:016x}"));
        Some(item)
    }).collect()
}
/// Only the root report of this exact process follows the terminal's OSC title.
pub fn apply_title(items: &mut Value,session: &str,block: &str,event: &Value)->bool {
    let Some(records)=items.as_array_mut() else {return false;};
    let mut changed=false;
    for record in records {
        if record["session"]==session && record["block"]==block && record["id"].as_str().is_none_or(str::is_empty)
            && event["owner"]["pid"].is_number() && record["ownerPid"]==event["owner"]["pid"] && record["owner"]==event["owner"]["name"] {
            let title=stable_title(&plain(&event["title"],256));
            let next=if title.is_empty() {record["reportedTitle"].clone()} else {json!(title)};
            if record["title"]!=next {record["title"]=next;changed=true;}
            if record["codexTitleEligible"]==true {
                let attention=json!(codex_attention_title(event["title"].as_str().unwrap_or("")));
                if record["codexTitleAttention"]!=attention {record["codexTitleAttention"]=attention;changed=true;}
            }
        }
    }
    changed
}
pub fn pane_key(session: &str,block: &str)->String {json!([session,block]).to_string()}
pub fn attention_count(items: &Value,seen: &Value)->usize {
    items.as_array().into_iter().flatten().filter(|item| {
        matches!(item["state"].as_str(),Some("blocked"|"error"|"done")) && item["attentionKey"].as_str().is_some_and(|key|seen.get(key)!=Some(&item["attentionVersion"]))
    }).count()
}
async fn open(endpoint: Endpoint)->Result<(Control,Value)> {
    let mut control=Control::connect(endpoint,None,Trace::default()).await?;
    control.call("client.set_label",json!({"label":"rex-android-activity"})).await?;
    // Passive server attachment permits read-only methods without joining sessions.
    let sessions=control.call("session.attach_all",json!({"event_scope":"session"})).await?["sessions"].clone();
    Ok((control,sessions))
}
async fn read(control: &mut Control,pane: &Value)->Result<Vec<Value>> {
    let session=&pane["session"];let window=&pane["window"];let block=&pane["block"];
    let sid=session["session_id"].as_str().context("missing session")?;
    let bid=block["block_id"].as_str().context("missing block")?;
    let status=match control.terminal(sid,bid,"program_status",json!({})).await {
        Ok(v)=>v,
        Err(e) if e.downcast_ref::<rex_core::control::RpcError>().is_some_and(|e|matches!(e.code.as_str(),"session_not_found"|"not_found"))=>return Ok(Vec::new()),
        Err(e)=>return Err(e),
    };
    if status["records"].as_array().is_none_or(Vec::is_empty) {return Ok(Vec::new());}
    let process=control.terminal(sid,bid,"process",json!({})).await?;
    let title=control.terminal(sid,bid,"title",json!({})).await.unwrap_or(Value::Null);
    Ok(records(&process,&status,&title,session,window,block))
}
// Read only a finished Codex turn immediately above its empty composer. Terminal
// chrome and command output also use bullets, so discard unrecognized boundaries.
fn codex_reply_preview(screen: &str) -> Option<String> {
    let lines: Vec<_> = screen.lines().collect();
    let prompt = lines.iter().rposition(|line| line.starts_with('›'))?;
    let composer = lines[prompt].trim_start_matches('›').trim();
    if !(composer.is_empty() || composer.starts_with("Ask Codex") || composer.starts_with("Type a message")) {
        return None;
    }
    let start = lines[..prompt].iter().rposition(|line| line.starts_with("• ") || line.starts_with('›'))?;
    let first = lines[start].strip_prefix("• ")?.trim();
    if first.is_empty() || first.starts_with("Worked for ") { return None; }
    let mut message = first.to_owned();
    let mut paragraph_break = false;
    for line in &lines[start + 1..prompt] {
        let text = line.trim();
        if text.is_empty() {paragraph_break=true;continue;}
        if text.starts_with("Worked for ") {break;}
        if !line.starts_with("  ") || text.starts_with(['└','▸','│','↳']) {return None;}
        message.push(if paragraph_break {'\n'} else {' '});
        message.push_str(text);
        paragraph_break=false;
    }
    Some(message.chars().filter(|c|*c=='\n' || !c.is_control()).take(640).collect())
}

pub async fn notification_preview(request: &Value) -> Result<String> {
    let endpoint=Endpoint::new(request["endpoint"].as_str().context("Missing host")?,Duration::from_secs(3))?;
    let session=request["session"].as_str().context("Missing session")?;
    let block=request["block"].as_str().context("Missing block")?;
    let mut control=Control::connect_reply(endpoint).await?;
    control.call("session.attach_all",json!({"event_scope":"session"})).await?;
    let screen=control.terminal(session,block,"format",json!({"area":{"from":{"tag":"active","x":0,"y":0}},
        "trim":true,"unwrap":true,"max_bytes":16384})).await?;
    if !screen["id"].is_null() || screen["eof"]==false {return Ok(String::new());}
    let Some(message)=screen["content"].as_str().and_then(codex_reply_preview) else {return Ok(String::new());};
    let status=control.terminal(session,block,"program_status",json!({})).await?;
    let process=control.terminal(session,block,"process",json!({})).await?;
    let live=records(&process,&status,&Value::Null,&Value::Null,&Value::Null,&Value::Null);
    let matches=live.iter().any(|r| r["canReply"]==true && r["state"]=="done" && r["message"]==""
        && r["attentionVersion"]==request["version"] && (r["app"]=="codex" || r["owner"]=="codex"));
    Ok(if matches {message} else {String::new()})
}

/// A single user-initiated input operation. Never take ownership or retry a write.
pub async fn reply(request: &Value) -> Result<()> {
    let field=|name: &str| request[name].as_str().filter(|s|!s.is_empty()).context("Incomplete alert destination");
    let session=field("session")?;
    let block=field("block")?;
    let version=field("version")?;
    let text=field("text")?;
    anyhow::ensure!(text.chars().count()<=4096 && !text.chars().any(char::is_control), "Use a single-line reply up to 4096 characters");
    let endpoint=Endpoint::new(field("endpoint")?,Duration::from_secs(6))?;
    let mut control=Control::connect_reply(endpoint).await?;
    control.call("session.attach_all",json!({"event_scope":"session"})).await?;
    let status=control.terminal(session,block,"program_status",json!({})).await?;
    let process=control.terminal(session,block,"process",json!({})).await?;
    let live=records(&process,&status,&Value::Null,&json!({"session_id":session}),&Value::Null,&json!({"block_id":block}));
    anyhow::ensure!(live.iter().any(|r| r["canReply"]==true && r["attentionVersion"]==version),
        "The agent or task has changed. Open the pane to continue.");
    control.terminal(session,block,"input",json!({"parts":[{"paste":text},{"key":"enter"}]})).await?;
    Ok(())
}

pub async fn scan(endpoint: Endpoint)->Result<Value> {
    tokio::time::timeout(Duration::from_secs(15),async {
        let (mut control,sessions)=open(endpoint).await?;
        let mut items=Vec::new();let mut panes=Vec::new();let mut partial=false;
        // A session stays unresolved until its complete pane list has been visited.
        let mut unresolved: std::collections::BTreeSet<_> = sessions.as_array().into_iter().flatten()
            .filter_map(|s| s["session_id"].as_str()).collect();
        let mut failed_panes=Vec::new();
        let deadline=tokio::time::Instant::now()+Duration::from_secs(10);
        'sessions: for (index,session) in sessions.as_array().into_iter().flatten().enumerate() {
            if index>=64 || panes.len()>=256 || tokio::time::Instant::now()>deadline {partial=true;break;}
            let Some(sid)=session["session_id"].as_str() else {continue;};
            let view=match control.call("session.view",json!({"session_id":sid})).await {Ok(v)=>v,Err(_)=>{partial=true;continue;}};
            for (index,window) in view["windows"].as_array().into_iter().flatten().enumerate() {
                for block in window["layers"].as_array().into_iter().flatten().flat_map(|l|l["blocks"].as_array().into_iter().flatten()) {
                    if block["creator_name"]!="com.superlogical.terminal" {continue;}
                    if panes.len()>=256 || items.len()>=1024 || tokio::time::Instant::now()>deadline {partial=true;break 'sessions;}
                    let pane=json!({"session":{"session_id":sid,"label":plain(&session["label"],256)},
                        "window":{"window_id":window["window_id"],"number":index+1,"label":plain(&window["label"],256)},
                        "block":{"block_id":block["block_id"],"label":plain(&block["label"],256)}});
                    match read(&mut control,&pane).await {
                        Ok(records)=>items.extend(records.into_iter().take(1024-items.len())),
                        Err(_)=>{partial=true;failed_panes.push(pane_key(sid,block["block_id"].as_str().unwrap_or("")));}
                    }
                    panes.push(pane);
                }
            }
            unresolved.remove(sid);
        }
        let _=control.close().await;
        Ok::<_,anyhow::Error>(json!({"unresolved":unresolved,"failed":failed_panes,"full":true,"items":items,"panes":panes,"partial":partial}))
    }).await.context("Activity refresh timed out")?
}
/// A failed read is not evidence that the pane's unread activity was cleared.
pub fn full_scan_items(scan: &Value, previous: &Value)->Value {
    if scan["partial"]!=true {return scan["items"].clone();}
    use std::collections::BTreeSet;
    let ids=|field: &str| scan[field].as_array().into_iter().flatten().filter_map(Value::as_str).collect::<BTreeSet<_>>();
    let unresolved=ids("unresolved");
    let failed=ids("failed");
    let visited: BTreeSet<_>=scan["panes"].as_array().into_iter().flatten().map(|p|
        pane_key(p["session"]["session_id"].as_str().unwrap_or(""),p["block"]["block_id"].as_str().unwrap_or(""))).collect();
    let mut items=scan["items"].as_array().cloned().unwrap_or_default();
    for record in previous.as_array().into_iter().flatten() {
        if items.len()>=1024 {break;}
        let session=record["session"].as_str().unwrap_or("");
        let key=pane_key(session,record["block"].as_str().unwrap_or(""));
        if failed.contains(key.as_str()) || (unresolved.contains(session) && !visited.contains(&key)) {
            items.push(record.clone());
        }
    }
    Value::Array(items)
}
pub async fn refresh(endpoint: Endpoint,panes: Vec<Value>)->Result<Value> {
    tokio::time::timeout(Duration::from_secs(15),async {
        let (mut control,_)=open(endpoint).await?;let mut items=Vec::new();let mut replaced=Vec::new();let mut partial=false;
        for pane in panes.into_iter().take(256) {
            match read(&mut control,&pane).await {
                Ok(records)=>{replaced.push(pane_key(pane["session"]["session_id"].as_str().unwrap_or(""),pane["block"]["block_id"].as_str().unwrap_or("")));items.extend(records.into_iter().take(1024-items.len()));},
                Err(_)=>partial=true,
            }
            if items.len()>=1024 {partial=true;break;}
        }
        let _=control.close().await;
        Ok::<_,anyhow::Error>(json!({"full":false,"items":items,"replace":replaced,"partial":partial}))
    }).await.context("Activity refresh timed out")?
}
#[cfg(test)] mod tests {
    use super::*;
    #[test]
    fn partial_scan_preserves_unread_only_for_unreadable_panes() {
        let previous=json!([{"session":"s","block":"failed"},{"session":"s","block":"cleared"},
            {"session":"s","block":"unvisited"},{"session":"deleted","block":"old"}]);
        let scan=json!({"partial":true,"unresolved":["s"],"failed":[pane_key("s","failed")],"items":[],
            "panes":[{"session":{"session_id":"s"},"block":{"block_id":"failed"}},
                     {"session":{"session_id":"s"},"block":{"block_id":"cleared"}}]});
        assert_eq!(full_scan_items(&scan,&previous),json!([previous[0],previous[2]]));
        assert_eq!(full_scan_items(&json!({"partial":false,"items":[]}),&previous),json!([]));
    }
    #[test]
    fn codex_preview_skips_tools_and_prior_turns() {
        let turn="› ask me anything\n\n• Which dinosaur should be\n  Rexling’s mascot?\n\n  Worked for 1s · 8:09 AM\n\n› Ask Codex to do anything\n";
        assert_eq!(codex_reply_preview(turn).as_deref(),Some("Which dinosaur should be Rexling’s mascot?"));
        assert!(codex_reply_preview("• Ran a command\n  └ output\n› Ask Codex to do anything").is_none());
        assert!(codex_reply_preview("• Old answer\n› Another question\n› Ask Codex to do anything").is_none());
    }
    #[tokio::test]
    #[ignore = "requires an explicitly supplied isolated Rex server"]
    async fn live_notification_reply_reaches_the_addressed_reader() {
        let server=std::env::var("REX_TEST_SERVER").unwrap();
        let endpoint=Endpoint::new(&server,Duration::from_secs(5)).unwrap();
        let mut setup=Control::connect_workspace(endpoint.clone(),None).await.unwrap();
        let script=r#"printf '\033]7501;state=done:app=codex\007\n• Which dinosaur?\n\n› Ask Codex to do anything\n'; IFS= read -r reply; if [ "$reply" = "Continue please" ]; then printf '\033]7501;state=working:app=codex\007'; fi; exec sleep 10"#;
        let session=setup.call("session.create",json!({"initial_windows":[{"layout":{"block":{"flavor":"com.superlogical.terminal.shell",
            "options":{"shell":"none","command":["/bin/sh","-c",script]}}}}]})).await.unwrap();
        let id=&session["session_id"];
        let block=&session["initial_windows"][0]["block_ids"][0];
        let record=tokio::time::timeout(Duration::from_secs(6),async {
            loop {
                let snapshot=scan(endpoint.clone()).await.unwrap();
                if let Some(r)=snapshot["items"].as_array().unwrap().iter().find(|r| r["block"]==*block && r["canReply"]==true) {break r.clone()}
                tokio::time::sleep(Duration::from_millis(60)).await;
            }
        }).await.unwrap();
        let mut request=json!({"endpoint":server,"session":id,"block":block,"version":"stale","text":"Continue please"});
        assert!(reply(&request).await.is_err());
        request["version"]=record["attentionVersion"].clone();
        assert_eq!(notification_preview(&request).await.unwrap(),"Which dinosaur?");
        reply(&request).await.unwrap();
        setup.attach(id.as_str().unwrap()).await.unwrap();
        let status=setup.terminal(id.as_str().unwrap(),block.as_str().unwrap(),"program_status",json!({})).await.unwrap();
        assert_eq!(status["records"][0]["state"],"working");
        setup.call("session.destroy",json!({"session_id":id})).await.unwrap();
    }
    #[test] fn live_owners_are_checked_but_completed_records_survive_exit() {
        let process=json!({"foreground":{"pid":2,"name":"fish"}});
        let status=json!({"records":[
            {"state":"working","owner":{"pid":1,"name":"codex"}},
            {"state":"blocked","owner":{"pid":2,"name":"other"}},
            {"state":"done","owner":{"pid":1,"name":"codex"},"title":"Ready","msg":"Result"},
            {"state":"error","owner":{"pid":1,"name":"codex"}},
            {"state":"future"},{"state":"working","owner":null}]});
        let items=records(&process,&status,&json!({}),&json!({"session_id":"s"}),&json!({"window_id":"w"}),&json!({"block_id":"b"}));
        assert_eq!(items.len(),3);assert_eq!(items[0]["state"],"done");assert_eq!(items[0]["app"],"codex");
        assert!(items.iter().all(|v|v["session"]=="s" && v["block"]=="b"));
    }
    #[test] fn root_titles_follow_live_osc_but_children_and_exited_owners_keep_their_titles() {
        let process=json!({"foreground":{"pid":2,"name":"codex"}});
        let status=json!({"records":[
            {"state":"working","owner":{"pid":2,"name":"codex"},"title":"Status title"},
            {"state":"blocked","id":"child","owner":{"pid":2,"name":"codex"},"title":"Child task"},
            {"state":"done","owner":{"pid":1,"name":"codex"},"title":"Previous result"}]});
        let mut items=json!(records(&process,&status,&json!({"owner":{"pid":2,"name":"codex"},"title":"Live task"}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(items[0]["title"],"Live task");assert_eq!(items[1]["title"],"Child task");assert_eq!(items[2]["title"],"Previous result");
        apply_title(&mut items,"s","b",&json!({"owner":{"pid":2,"name":"codex"},"title":"⠙ Changed task"}));
        assert_eq!(items[0]["title"],"Changed task");assert_eq!(items[1]["title"],"Child task");assert_eq!(items[2]["title"],"Previous result");
        apply_title(&mut items,"s","b",&json!({"owner":{"pid":99,"name":"codex"},"title":"Wrong owner"}));
        assert_eq!(items[0]["title"],"Changed task");
        apply_title(&mut items,"other","b",&json!({"owner":{"pid":2,"name":"codex"},"title":"Wrong session"}));
        assert_eq!(items[0]["title"],"Changed task");
        apply_title(&mut items,"s","b",&json!({"owner":{"pid":2,"name":"codex"},"title":""}));
        assert_eq!(items[0]["title"],"Status title");
    }

    #[test] fn seen_stamps_ignore_title_animation_and_new_reports_realert() {
        let process=json!({"foreground":{"pid":1,"name":"codex"}});
        let report=|msg:&str|json!({"records":[{"state":"blocked","kind":"permission","owner":{"pid":1,"name":"codex"},"msg":msg,"updated_at":"2026-11-02T00:00:00Z"}]});
        let mut items=json!(records(&process,&report("Approve"),&json!({}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(attention_count(&items,&json!({})),1);
        let key=items[0]["attentionKey"].as_str().unwrap().to_owned();let seen=json!({key:items[0]["attentionVersion"]});
        assert_eq!(attention_count(&items,&seen),0);
        apply_title(&mut items,"s","b",&json!({"owner":{"pid":1,"name":"codex"},"title":"⠋ Task"}));
        assert!(!apply_title(&mut items,"s","b",&json!({"owner":{"pid":1,"name":"codex"},"title":"⠙ Task"})));
        assert_eq!(attention_count(&items,&seen),0);
        let changed=json!(records(&process,&report("A new approval"),&json!({}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(attention_count(&changed,&seen),1);
    }

    #[test] fn completions_badge_until_seen_and_new_finishes_relight_it() {
        for app in ["codex","claude"] {
            let process=json!({"foreground":{"pid":7,"name":app}});
            let report=|state:&str,msg:&str|json!({"records":[{"state":state,"owner":{"pid":7,"name":app},"msg":msg}]});
            let make=|state:&str,msg:&str|json!(records(&process,&report(state,msg),&json!({}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
            let mut items=make("done","Result ready");
            assert_eq!(attention_count(&items,&json!({})),1);
            let key=items[0]["attentionKey"].as_str().unwrap().to_owned();let seen=json!({key:items[0]["attentionVersion"]});
            assert_eq!(attention_count(&items,&seen),0);
            apply_title(&mut items,"s","b",&json!({"owner":{"pid":7,"name":app},"title":"New animated title"}));
            assert_eq!(attention_count(&items,&seen),0);
            assert_eq!(attention_count(&make("done","Next result"),&seen),1);
            for state in ["working","idle"] {assert_eq!(attention_count(&make(state,""),&json!({})),0);}
        }
    }

    #[test] fn codex_attention_signal_is_explicit_owned_root_work_and_clears_on_resume() {
        let process=json!({"foreground":{"pid":7,"name":"codex"}});
        let status=json!({"records":[{"state":"working","owner":{"pid":7,"name":"codex"}},
            {"state":"working","id":"child","owner":{"pid":7,"name":"codex"}}]});
        for title in ["[!] Action Required | Task","[ . ] Action Required | Task","[.  ] Action Required | Task"] {
            let mut items=json!(records(&process,&status,&json!({"title":title,"owner":{"pid":7,"name":"codex"}}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
            assert_eq!(items[0]["state"],"working"); // Native emits a guarded signal; Kotlin preference controls inference.
            assert_eq!(items[0]["codexTitleAttention"],true);assert_eq!(items[1]["codexTitleAttention"],false);
            assert!(!apply_title(&mut items,"s","b",&json!({"title":"Normal","owner":{"pid":8,"name":"codex"}})));
            assert!(apply_title(&mut items,"s","b",&json!({"title":"⠋ Task","owner":{"pid":7,"name":"codex"}})));
            assert_eq!(items[0]["codexTitleAttention"],false);
        }
        for title in ["Action Required | Task","[abc] Action Required | Task","[!] Discuss Action Required | Task","[!] Action Required","[ ] Action Required | Task"] {assert!(!codex_attention_title(title));}
        let wrong=json!(records(&process,&status,&json!({"title":"[!] Action Required | Task","owner":{"pid":8,"name":"codex"}}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(wrong[0]["codexTitleAttention"],false);
        let claude=json!(records(&json!({"foreground":{"pid":7,"name":"claude"}}),&json!({"records":[{"state":"working","owner":{"pid":7,"name":"claude"}}]}),&json!({"title":"[!] Action Required | Task","owner":{"pid":7,"name":"claude"}}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(claude[0]["codexTitleEligible"],false);
    }

}
