// SPDX-License-Identifier: GPL-3.0-or-later
//! publik edition: "Sign in with publik" inside the app (publik/README.md).
//!
//!   publik-webview <embed_url> [--at X,Y]
//!
//! Shows publik's sign-in page (`embed_url` of POST /installs or GET /wallet) in a 480x720 window
//! over the app, in the system web view (WKWebView, WebView2, WebKitGTK), the way publik's module
//! does it (publikhq.com/sdk/publik.rs.md, "Inside the app"): a store that keeps nothing, no new
//! windows, never the system browser. Prints `done` once a page whose path starts with
//! /embed/done has loaded, `closed` when the person closes the window, then exits 0.
//! `--at X,Y` puts the window's top left corner there (logical points).

use tao::dpi::{LogicalPosition, LogicalSize};
use tao::event::{Event, WindowEvent};
use tao::event_loop::{ControlFlow, EventLoopBuilder};
use tao::window::WindowBuilder;
use wry::{NewWindowResponse, PageLoadEvent, WebViewBuilder};

enum Nudge {
    Done,
}

fn path_of(url: &str) -> &str {
    let rest = url.split_once("://").map(|(_, r)| r).unwrap_or(url);
    rest.find('/').map(|i| &rest[i..]).unwrap_or("/")
}

fn main() {
    let mut args = std::env::args().skip(1);
    let mut url = None;
    let mut at: Option<(f64, f64)> = None;
    while let Some(a) = args.next() {
        match a.as_str() {
            "--at" => {
                at = args.next().and_then(|v| {
                    let (x, y) = v.split_once(',')?;
                    Some((x.trim().parse().ok()?, y.trim().parse().ok()?))
                })
            }
            _ => url = Some(a),
        }
    }
    let Some(url) = url.filter(|u| u.starts_with("https://") || u.starts_with("http://127.0.0.1") || u.starts_with("http://localhost")) else {
        eprintln!("usage: publik-webview <embed_url> [--at X,Y]");
        println!("closed");
        std::process::exit(2);
    };

    let event_loop = EventLoopBuilder::<Nudge>::with_user_event().build();
    let proxy = event_loop.create_proxy();
    let mut wb = WindowBuilder::new()
        .with_title("Sign in with publik")
        .with_inner_size(LogicalSize::new(480.0, 720.0))
        .with_always_on_top(true);
    if let Some((x, y)) = at {
        wb = wb.with_position(LogicalPosition::new(x, y));
    }
    let window = wb.build(&event_loop).expect("window");

    let builder = WebViewBuilder::new()
        .with_url(&url)
        .with_incognito(true)
        // no new window, and never the system browser
        .with_new_window_req_handler(|_, _| NewWindowResponse::Deny)
        // no link goes to another app
        .with_navigation_handler(|u: String| {
            ["https:", "http:", "about:", "blob:", "data:"].iter().any(|s| u.starts_with(s))
        })
        .with_on_page_load_handler(move |ev, u| {
            // after the done page loaded, so its server work (a payment's return) is over
            if matches!(ev, PageLoadEvent::Finished) && path_of(&u).starts_with("/embed/done") {
                let _ = proxy.send_event(Nudge::Done);
            }
        });
    #[cfg(target_os = "linux")]
    let _webview = {
        use tao::platform::unix::WindowExtUnix;
        use wry::WebViewBuilderExtUnix;
        builder.build_gtk(window.default_vbox().expect("vbox")).expect("webview")
    };
    #[cfg(not(target_os = "linux"))]
    let _webview = builder.build(&window).expect("webview");

    event_loop.run(move |event, _, flow| {
        *flow = ControlFlow::Wait;
        let out = match event {
            Event::UserEvent(Nudge::Done) => "done",
            Event::WindowEvent { event: WindowEvent::CloseRequested, .. } => "closed",
            _ => return,
        };
        println!("{out}");
        std::process::exit(0);
    });
}

#[cfg(test)]
mod tests {
    #[test]
    fn paths() {
        assert_eq!(super::path_of("https://publikhq.com/embed/done?x=1"), "/embed/done?x=1");
        assert_eq!(super::path_of("https://publikhq.com"), "/");
    }
}
