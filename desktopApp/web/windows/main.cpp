// StreamLah's pages on Windows: WebView2 in a process of its own, told what to do line by line (JSON) and ending with the app.
#define UNICODE
#define _UNICODE
// Windows 10 and later (WebView2, and the window's DPI), whatever the compiler takes by default.
#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0A00
#endif
#ifndef WINVER
#define WINVER 0x0A00
#endif
#include <windows.h>
#include <objbase.h>
#include <shlwapi.h>
#include "WebView2.h"
#include <algorithm>
#include <atomic>
#include <functional>
#include <map>
#include <memory>
#include <string>
#include <vector>
#include <cstdio>

using std::wstring; using std::string;

static wstring wide(const string &s) { int n = MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), nullptr, 0); wstring w(n, 0); MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), w.data(), n); return w; }
static string narrow(const wstring &w) { int n = WideCharToMultiByte(CP_UTF8, 0, w.data(), (int)w.size(), nullptr, 0, nullptr, nullptr); string s(n, 0); WideCharToMultiByte(CP_UTF8, 0, w.data(), (int)w.size(), s.data(), n, nullptr, nullptr); return s; }
static string quote(const wstring &w) {
  string s = narrow(w), o = "\"";
  for (unsigned char c : s) { if (c == '"' || c == '\\') { o += '\\'; o += c; } else if (c < 32) { char b[8]; snprintf(b, sizeof b, "\\u%04x", c); o += b; } else o += c; }
  return o + "\"";
}
static CRITICAL_SECTION outLock;
static void say(const string &l) { EnterCriticalSection(&outLock); string t = l + "\n"; DWORD n; WriteFile(GetStdHandle(STD_OUTPUT_HANDLE), t.data(), (DWORD)t.size(), &n, nullptr); LeaveCriticalSection(&outLock); }

// What the app says: an object of words, numbers (true is 1), objects of words and lists of words.
struct Line { std::map<string, wstring> s; std::map<string, long> n; std::map<string, double> d; std::map<string, std::map<wstring, wstring>> o; std::map<string, std::vector<wstring>> a; };
struct Parser {
  const string &t; size_t i = 0; explicit Parser(const string &x) : t(x) {}
  void ws() { while (i < t.size() && (t[i] == ' ' || t[i] == '\t')) i++; }
  string str() {
    string o; i++;
    while (i < t.size() && t[i] != '"') {
      if (t[i] == '\\' && i + 1 < t.size()) {
        char c = t[++i];
        if (c == 'n') o += '\n'; else if (c == 't') o += '\t'; else if (c == 'r') o += '\r'; else if (c == 'b') o += '\b'; else if (c == 'f') o += '\f';
        else if (c == 'u' && i + 4 < t.size()) {
          auto hex = [&](size_t at) { return (unsigned)strtoul(t.substr(at, 4).c_str(), nullptr, 16); };
          unsigned u = hex(i + 1); i += 4; wstring w(1, (wchar_t)u);
          if (u >= 0xD800 && u < 0xDC00 && i + 6 < t.size() && t[i + 1] == '\\' && t[i + 2] == 'u') { w += (wchar_t)hex(i + 3); i += 6; }
          o += narrow(w);
        } else o += c;
        i++;
      } else o += t[i++];
    }
    i++; return o;
  }
  bool object(std::function<void(const string &)> value) {
    ws(); if (i >= t.size() || t[i] != '{') return false; i++;
    for (;;) { ws(); if (i >= t.size()) return false; if (t[i] == '}') { i++; return true; } if (t[i] == ',') { i++; continue; } if (t[i] != '"') return false; string k = str(); ws(); if (i >= t.size() || t[i] != ':') return false; i++; ws(); value(k); }
  }
  bool line(Line &l) { return object([&](const string &k) {
    if (t[i] == '"') l.s[k] = wide(str());
    else if (t[i] == '{') { auto &m = l.o[k]; object([&](const string &q) { if (t[i] == '"') m[wide(q)] = wide(str()); else while (i < t.size() && t[i] != ',' && t[i] != '}') i++; }); }
    else if (t[i] == '[') { auto &v = l.a[k]; i++;
      for (;;) { ws(); if (i >= t.size()) return; if (t[i] == ']') { i++; return; } if (t[i] == ',') { i++; continue; } if (t[i] == '"') v.push_back(wide(str())); else while (i < t.size() && t[i] != ',' && t[i] != ']') i++; } }
    else if (t.compare(i, 4, "true") == 0) { i += 4; l.n[k] = 1; l.d[k] = 1; }
    else { size_t b = i; while (i < t.size() && t[i] != ',' && t[i] != '}') i++; l.n[k] = atol(t.substr(b, i - b).c_str()); l.d[k] = atof(t.substr(b, i - b).c_str()); }
  }); }
};

// A COM callback from a function.
template <class I> struct Call;
#define CALLBACK_OF(I, ARGS, PASS)                                                                                   \
  template <> struct Call<I> : I {                                                                                   \
    std::function<HRESULT ARGS> f; std::atomic<ULONG> refs{1};                                                        \
    explicit Call(std::function<HRESULT ARGS> x) : f(std::move(x)) {}                                                \
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID id, void **o) override { if (id == __uuidof(IUnknown) || id == IID_##I) { *o = this; AddRef(); return S_OK; } *o = nullptr; return E_NOINTERFACE; } \
    ULONG STDMETHODCALLTYPE AddRef() override { return ++refs; }                                                     \
    ULONG STDMETHODCALLTYPE Release() override { ULONG n = --refs; if (!n) delete this; return n; }                  \
    HRESULT STDMETHODCALLTYPE Invoke ARGS override { return f PASS; }                                                \
  };
CALLBACK_OF(ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler, (HRESULT a, ICoreWebView2Environment *b), (a, b))
CALLBACK_OF(ICoreWebView2CreateCoreWebView2ControllerCompletedHandler, (HRESULT a, ICoreWebView2Controller *b), (a, b))
CALLBACK_OF(ICoreWebView2NavigationStartingEventHandler, (ICoreWebView2 *a, ICoreWebView2NavigationStartingEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2WebResourceRequestedEventHandler, (ICoreWebView2 *a, ICoreWebView2WebResourceRequestedEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2WebMessageReceivedEventHandler, (ICoreWebView2 *a, ICoreWebView2WebMessageReceivedEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2NewWindowRequestedEventHandler, (ICoreWebView2 *a, ICoreWebView2NewWindowRequestedEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2AcceleratorKeyPressedEventHandler, (ICoreWebView2Controller *a, ICoreWebView2AcceleratorKeyPressedEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2PermissionRequestedEventHandler, (ICoreWebView2 *a, ICoreWebView2PermissionRequestedEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2ProcessFailedEventHandler, (ICoreWebView2 *a, ICoreWebView2ProcessFailedEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2ExecuteScriptCompletedHandler, (HRESULT a, LPCWSTR b), (a, b))
CALLBACK_OF(ICoreWebView2GetCookiesCompletedHandler, (HRESULT a, ICoreWebView2CookieList *b), (a, b))
CALLBACK_OF(ICoreWebView2CapturePreviewCompletedHandler, (HRESULT a), (a))
CALLBACK_OF(ICoreWebView2AddScriptToExecuteOnDocumentCreatedCompletedHandler, (HRESULT a, LPCWSTR b), (a, b))
CALLBACK_OF(ICoreWebView2FocusChangedEventHandler, (ICoreWebView2Controller *a, IUnknown *b), (a, b))
CALLBACK_OF(ICoreWebView2CallDevToolsProtocolMethodCompletedHandler, (HRESULT a, LPCWSTR b), (a, b))
template <class I, class F> static I *call(F f) { return new Call<I>(f); }
template <class T> static T *as(IUnknown *u, REFIID id) { T *o = nullptr; if (u) u->QueryInterface(id, (void **)&o); return o; }
static wstring take(LPWSTR p) { wstring w = p ? p : L""; CoTaskMemFree(p); return w; }
static wstring lower(wstring s) { for (auto &c : s) c = towlower(c); return s; }

static ICoreWebView2Environment *env = nullptr;
static bool failed = false;
static std::vector<std::function<void()>> early;

struct Page {
  long n; HWND window = nullptr; ICoreWebView2Controller *control = nullptr; ICoreWebView2 *view = nullptr; wstring stopAt; bool shown = false, gone = false, dead = false;
  // A website the person browses (StreamLah's Websites): ad servers never asked, pop-ups and jumps to other sites stopped and told.
  bool site = false, popups = true, filtered = false; std::vector<wstring> blocked;
  // Off on a site the person let ads on ("shield"): its ad servers asked as any other.
  bool shielded = true;
  // The app asked it to go somewhere (an address typed, Open anyway): that may be another site.
  bool asked = false;
  // The page itself, on its way: whether it may be opened is said as it starts, never by the rules for what a page loads.
  wstring going;
  // Drawn in StreamLah's window: its pictures sent there as they change, while this runs.
  bool mirrored = false, capturing = false; string lastFrame;
  std::vector<std::function<void()>> early;
  void when(std::function<void()> f) { if (dead) f(); else if (view) f(); else early.push_back(f); }
  void fit() { if (!control) return; RECT r; GetClientRect(window, &r); control->put_Bounds(r); }
};
static std::map<long, std::shared_ptr<Page>> pages;
// Pages may be looked inside (Settings › Browser › Let pages be inspected): F12, Ctrl+Shift+I and Inspect on a right-click open Chrome's DevTools.
static bool inspectable = false;
static void letInspect(Page &p) { if (!p.view) return; ICoreWebView2Settings *s = nullptr; p.view->get_Settings(&s); if (s) { s->put_AreDevToolsEnabled(inspectable ? TRUE : FALSE); s->Release(); } }

static string base64(const string &b) {
  static const char *a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  string o; o.reserve((b.size() + 2) / 3 * 4);
  for (size_t i = 0; i < b.size(); i += 3) {
    unsigned v = (unsigned char)b[i] << 16 | (i + 1 < b.size() ? (unsigned char)b[i + 1] << 8 : 0) | (i + 2 < b.size() ? (unsigned char)b[i + 2] : 0);
    o += a[v >> 18 & 63]; o += a[v >> 12 & 63]; o += i + 1 < b.size() ? a[v >> 6 & 63] : '='; o += i + 2 < b.size() ? a[v & 63] : '=';
  }
  return o;
}
/** A picture of the page as it is now, sent to the app when it changed. */
static void frame(std::shared_ptr<Page> p) {
  if (!p->view || p->capturing || p->gone) return;
  IStream *s = nullptr; if (FAILED(CreateStreamOnHGlobal(nullptr, TRUE, &s)) || !s) return;
  p->capturing = true;
  HRESULT r = p->view->CapturePreview(COREWEBVIEW2_CAPTURE_PREVIEW_IMAGE_FORMAT_JPEG, s, call<ICoreWebView2CapturePreviewCompletedHandler>([p, s](HRESULT r) -> HRESULT {
    p->capturing = false;
    HGLOBAL g = nullptr; STATSTG st = {};
    if (SUCCEEDED(r) && p->mirrored && !p->gone && SUCCEEDED(GetHGlobalFromStream(s, &g)) && SUCCEEDED(s->Stat(&st, STATFLAG_NONAME)) && st.cbSize.QuadPart > 0) {
      void *b = GlobalLock(g);
      if (b) { string jpeg((const char *)b, (size_t)st.cbSize.QuadPart); GlobalUnlock(g); if (jpeg != p->lastFrame) { p->lastFrame = jpeg; say("{\"p\":" + std::to_string(p->n) + ",\"frame\":\"" + base64(jpeg) + "\"}"); } }
    }
    s->Release(); return S_OK; }));
  if (FAILED(r)) { p->capturing = false; s->Release(); }
}
/** Its page drawn in StreamLah's window, [w]×[h] points: it stays out of sight here, its pictures sent as they change. */
static void mirror(std::shared_ptr<Page> p, double w, double h) {
  UINT d = GetDpiForWindow(p->window);
  RECT r = {0, 0, MulDiv((int)w, d, 96), MulDiv((int)h, d, 96)};
  AdjustWindowRectExForDpi(&r, (DWORD)GetWindowLongW(p->window, GWL_STYLE), FALSE, (DWORD)GetWindowLongW(p->window, GWL_EXSTYLE), d);
  SetWindowPos(p->window, nullptr, 0, 0, r.right - r.left, r.bottom - r.top, SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE);
  p->fit();
  if (p->mirrored) return;
  p->mirrored = true; p->lastFrame.clear();
  SetTimer(p->window, 1, 150, nullptr);
}
/** The browser's own window under the page, which takes its mouse (in WebView2's browser process, a child of this one's). */
static HWND browserWindow(HWND top) {
  struct Find { HWND render = nullptr, widget = nullptr; } f;
  EnumChildWindows(top, [](HWND w, LPARAM l) -> BOOL {
    auto f = (Find *)l; wchar_t c[64] = {}; GetClassNameW(w, c, 64);
    if (!wcscmp(c, L"Chrome_RenderWidgetHostHWND")) { f->render = w; return FALSE; }
    if (!wcscmp(c, L"Chrome_WidgetWin_1")) f->widget = w;
    return TRUE; }, (LPARAM)&f);
  return f.render ? f.render : f.widget;
}
/** The person's pointer in StreamLah's window, at [x], [y] points from the page's top left. */
static void pointer(Page &p, const wstring &kind, double x, double y) {
  HWND to = browserWindow(p.window); if (!to) return;
  UINT d = GetDpiForWindow(p.window);
  POINT at = {(LONG)(x * d / 96), (LONG)(y * d / 96)}; MapWindowPoints(p.window, to, &at, 1);
  UINT m = kind == L"down" ? WM_LBUTTONDOWN : kind == L"up" ? WM_LBUTTONUP : WM_MOUSEMOVE;
  WPARAM keys = kind == L"down" || kind == L"drag" ? MK_LBUTTON : 0;
  PostMessageW(to, m, keys, MAKELPARAM((short)at.x, (short)at.y));
}

static LRESULT CALLBACK proc(HWND w, UINT m, WPARAM a, LPARAM b) {
  Page *p = (Page *)GetWindowLongPtrW(w, GWLP_USERDATA);
  if (p && m == WM_SIZE) p->fit();
  if (p && m == WM_TIMER) { auto i = pages.find(p->n); if (i != pages.end()) frame(i->second); return 0; }
  if (p && m == WM_CLOSE) { say("{\"p\":" + std::to_string(p->n) + ",\"shut\":true}"); ShowWindow(w, SW_HIDE); return 0; }
  return DefWindowProcW(w, m, a, b);
}
/** The server of an address, in small letters ("" where it has none). */
static wstring hostOf(const wstring &u) {
  size_t a = u.find(L"://"); if (a == wstring::npos) return L""; a += 3;
  size_t b = u.find_first_of(L"/?#", a); wstring h = u.substr(a, b == wstring::npos ? wstring::npos : b - a);
  size_t at = h.rfind(L'@'); if (at != wstring::npos) h = h.substr(at + 1);
  size_t c = h.rfind(L':'); if (c != wstring::npos && h.find(L']') == wstring::npos) h = h.substr(0, c);
  return lower(h);
}
/** [host] or a server under it is one of an ad's ([Page.blocked], sorted). */
static bool isAd(const Page &p, wstring h) {
  for (;;) {
    if (std::binary_search(p.blocked.begin(), p.blocked.end(), h)) return true;
    size_t dot = h.find(L'.'); if (dot == wstring::npos || h.find(L'.', dot + 1) == wstring::npos) return false;
    h = h.substr(dot + 1);
  }
}
/** The filter lists' servers (EasyList's, EasyPrivacy's), sorted, as the app last gave them: for a website the person browses. */
/** The sites whose pages may not send themselves to another ("strict"), sorted: those added as sources. Any other's go where they like. */
static std::vector<wstring> strictSites;
static wstring filterId; static std::vector<wstring> filterAny, filterThird, filterPages;
static bool under(const std::vector<wstring> &set, wstring h) {
  for (;;) {
    if (std::binary_search(set.begin(), set.end(), h)) return true;
    size_t dot = h.find(L'.'); if (dot == wstring::npos || h.find(L'.', dot + 1) == wstring::npos) return false;
    h = h.substr(dot + 1);
  }
}
static wstring siteOf(const wstring &host) { size_t a = host.rfind(L'.'); if (a == wstring::npos || a == 0) return host; size_t b = host.rfind(L'.', a - 1); return b == wstring::npos ? host : host.substr(b + 1); }
static bool under(const wstring &u, const wstring &at) { return !at.empty() && u.rfind(at, 0) == 0 && (u.size() == at.size() || u[at.size()] == L'/' || u[at.size()] == L'?' || u[at.size()] == L'#'); }

static void open(long n, wstring watch = L"", std::vector<wstring> block = {}, bool site = false, bool popups = true, wstring filters = L"", bool privately = false, bool shielded = true) {
  auto p = std::make_shared<Page>(); p->n = n; pages[n] = p; p->shielded = shielded;
  p->site = site; p->popups = popups; p->filtered = !filters.empty() && filters == filterId; p->blocked = std::move(block); for (auto &h : p->blocked) h = lower(h); std::sort(p->blocked.begin(), p->blocked.end());
  // Drawn, so that it runs as a page in view does, but nowhere to be seen.
  p->window = CreateWindowExW(WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE, L"StreamLahWeb", L"Streamlah", WS_OVERLAPPEDWINDOW, -20000, -20000, 1000, 760, nullptr, nullptr, GetModuleHandleW(nullptr), nullptr);
  SetWindowLongPtrW(p->window, GWLP_USERDATA, (LONG_PTR)p.get());
  ShowWindow(p->window, SW_SHOWNOACTIVATE);
  auto make = [p, watch, privately] {
    auto give = [p] { p->dead = !p->view; auto all = std::move(p->early); p->early.clear(); for (auto &f : all) f(); };
    if (!env) { give(); return; }
    auto made = call<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>([p, give, watch](HRESULT r, ICoreWebView2Controller *c) -> HRESULT {
      if (FAILED(r) || !c || p->gone) { if (c) c->Close(); give(); return S_OK; }
      c->AddRef(); p->control = c; c->get_CoreWebView2(&p->view); p->fit();
      EventRegistrationToken t;
      ICoreWebView2Settings *s = nullptr; p->view->get_Settings(&s);
      if (s) { s->put_AreDefaultScriptDialogsEnabled(FALSE); s->put_AreDevToolsEnabled(inspectable ? TRUE : FALSE); s->put_IsStatusBarEnabled(FALSE);
        // A swipe along a touch screen or a precision touchpad goes back and forward, as in Edge.
        ICoreWebView2Settings6 *s6 = as<ICoreWebView2Settings6>(s, IID_ICoreWebView2Settings6); if (s6) { s6->put_IsSwipeNavigationEnabled(TRUE); s6->Release(); }
        s->Release(); }
      p->view->add_NavigationStarting(call<ICoreWebView2NavigationStartingEventHandler>([p](ICoreWebView2 *, ICoreWebView2NavigationStartingEventArgs *a) -> HRESULT {
        LPWSTR u = nullptr; a->get_Uri(&u); wstring w = take(u); bool ours = p->asked; p->asked = false; p->going = w;
        // A website's page sent to another site: an ad's never; otherwise only where the person pressed a link to it (or it was sent on from there).
        if (p->site) {
          LPWSTR f = nullptr; p->view->get_Source(&f); wstring from = hostOf(take(f)), host = hostOf(w);
          if (!host.empty() && !from.empty() && siteOf(host) != siteOf(from)) {
            BOOL mine = FALSE, sent = FALSE; a->get_IsUserInitiated(&mine); a->get_IsRedirected(&sent);
            bool again = false; ICoreWebView2NavigationStartingEventArgs3 *a3 = as<ICoreWebView2NavigationStartingEventArgs3>(a, IID_ICoreWebView2NavigationStartingEventArgs3);
            if (a3) { COREWEBVIEW2_NAVIGATION_KIND k = COREWEBVIEW2_NAVIGATION_KIND_NEW_DOCUMENT; a3->get_NavigationKind(&k); again = k != COREWEBVIEW2_NAVIGATION_KIND_NEW_DOCUMENT; a3->Release(); }
            if ((p->shielded && (isAd(*p, host) || (p->filtered && under(filterPages, host)))) || (!p->popups && under(strictSites, from) && !ours && !mine && !sent && !again)) { a->put_Cancel(TRUE); say("{\"p\":" + std::to_string(p->n) + ",\"stop\":\"jump\",\"host\":" + quote(host) + ",\"url\":" + quote(w) + "}"); return S_OK; }
          }
        }
        if (under(w, p->stopAt) || !(w.rfind(L"http", 0) == 0 || w.rfind(L"about:", 0) == 0 || w.rfind(L"blob:", 0) == 0 || w.rfind(L"data:", 0) == 0)) a->put_Cancel(TRUE);
        say("{\"p\":" + std::to_string(p->n) + ",\"go\":" + quote(w) + "}"); return S_OK; }), &t);
      p->view->add_WebResourceRequested(call<ICoreWebView2WebResourceRequestedEventHandler>([p](ICoreWebView2 *, ICoreWebView2WebResourceRequestedEventArgs *a) -> HRESULT {
        ICoreWebView2WebResourceRequest *q = nullptr; a->get_Request(&q); if (!q) return S_OK;
        LPWSTR u = nullptr, m = nullptr; q->get_Uri(&u); q->get_Method(&m); wstring w = take(u), k = take(m);
        // An ad's server is never asked, told to the shield. What asked is refused as by Chrome's ad blockers: its address becomes
        // one the browser won't open (port 1 is barred to pages, before any network or proxy). An empty answer (403) in its place
        // told the page the server was there, and ad blocker tests said that nothing was blocked.
        wstring host = hostOf(w); bool listed = false, page = !p->going.empty() && w.substr(0, w.find(L'#')) == p->going.substr(0, p->going.find(L'#'));
        if (p->filtered && !page && !host.empty()) {
          listed = under(filterAny, host);
          if (!listed && under(filterThird, host)) { LPWSTR f = nullptr; p->view->get_Source(&f); wstring from = hostOf(take(f)); listed = from.empty() || siteOf(from) != siteOf(host); }
        }
        if (p->shielded && !page && (listed || (!p->blocked.empty() && isAd(*p, host)))) {
          ICoreWebView2WebResourceResponse *none = nullptr;
          if (FAILED(q->put_Uri(L"https://0.0.0.0:1/")) && env && SUCCEEDED(env->CreateWebResourceResponse(nullptr, 403, L"Blocked", L"", &none)) && none) { a->put_Response(none); none->Release(); }
          if (p->site) say("{\"p\":" + std::to_string(p->n) + ",\"ask\":" + quote(L"slshield:ad:" + w) + ",\"m\":\"GET\"}");
          q->Release(); return S_OK;
        }
        q->Release();
        say("{\"p\":" + std::to_string(p->n) + ",\"ask\":" + quote(w) + ",\"m\":" + quote(k) + "}"); return S_OK; }), &t);
      ICoreWebView2_22 *v22 = as<ICoreWebView2_22>(p->view, IID_ICoreWebView2_22);
      if (v22) { v22->AddWebResourceRequestedFilterWithRequestSourceKinds(L"*", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL, COREWEBVIEW2_WEB_RESOURCE_REQUEST_SOURCE_KINDS_ALL); v22->Release(); }
      else p->view->AddWebResourceRequestedFilter(L"*", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL);
      p->view->add_NewWindowRequested(call<ICoreWebView2NewWindowRequestedEventHandler>([p](ICoreWebView2 *v, ICoreWebView2NewWindowRequestedEventArgs *a) -> HRESULT {
        a->put_Handled(TRUE);
        // A link opened with Ctrl or the middle button: in a new tab of the Browser's, behind this one, as Chrome's.
        { BOOL mine = FALSE; a->get_IsUserInitiated(&mine);
          if (p->site && mine && ((GetKeyState(VK_CONTROL) & 0x8000) || (GetAsyncKeyState(VK_MBUTTON) & 0x8000))) { LPWSTR u = nullptr; a->get_Uri(&u); wstring w = take(u); if (w.rfind(L"http", 0) == 0) { say("{\"p\":" + std::to_string(p->n) + ",\"tab\":" + quote(w) + "}"); return S_OK; } } }
        if (p->site && !p->popups) { LPWSTR u = nullptr; a->get_Uri(&u); wstring w = take(u); say("{\"p\":" + std::to_string(p->n) + ",\"stop\":\"popup\",\"host\":" + quote(hostOf(w)) + ",\"url\":" + quote(w) + "}"); return S_OK; }
        BOOL mine = FALSE; a->get_IsUserInitiated(&mine); LPWSTR u = nullptr; a->get_Uri(&u); wstring w = take(u); if (p->shown && mine) v->Navigate(w.c_str()); return S_OK; }), &t);
      // The page clicked (it takes the keyboard): told to the app, whose drawer over it closes, as a click outside it would.
      c->add_GotFocus(call<ICoreWebView2FocusChangedEventHandler>([p](ICoreWebView2Controller *, IUnknown *) -> HRESULT { say("{\"p\":" + std::to_string(p->n) + ",\"pressed\":true}"); return S_OK; }), &t);
      // A browser's keys pressed in the page (Ctrl+T, Ctrl+W, Ctrl+Tab, Alt+Left…): told to the app, whose Browser does them, as a Mac's are.
      if (p->site) c->add_AcceleratorKeyPressed(call<ICoreWebView2AcceleratorKeyPressedEventHandler>([](ICoreWebView2Controller *, ICoreWebView2AcceleratorKeyPressedEventArgs *a) -> HRESULT {
        COREWEBVIEW2_KEY_EVENT_KIND kind; a->get_KeyEventKind(&kind);
        if (kind != COREWEBVIEW2_KEY_EVENT_KIND_KEY_DOWN && kind != COREWEBVIEW2_KEY_EVENT_KIND_SYSTEM_KEY_DOWN) return S_OK;
        UINT k = 0; a->get_VirtualKey(&k);
        bool ctrl = GetKeyState(VK_CONTROL) & 0x8000, shift = GetKeyState(VK_SHIFT) & 0x8000, alt = GetKeyState(VK_MENU) & 0x8000;
        std::string said;
        if (ctrl && k == VK_TAB) said = shift ? "tab<" : "tab";
        else if (ctrl && !alt && (k == VK_NEXT || k == VK_PRIOR)) said = k == VK_PRIOR ? "tab<" : "tab";
        else if (!ctrl && alt && (k == VK_LEFT || k == VK_RIGHT)) said = k == VK_LEFT ? "[" : "]";
        else if (!ctrl && !alt && k == VK_F5) said = "r";
        else if (!ctrl && !alt && k == VK_F6) said = "f6";
        else if (ctrl && alt && !shift && k == 'P') said = "pip";
        else if (ctrl && !alt) {
          if (k >= '1' && k <= '9') said = std::string(1, (char)k);
          else switch (k) {
            case 'T': said = shift ? "T" : "t"; break; case 'W': said = "w"; break; case 'R': said = "r"; break; case 'L': said = "l"; break;
            case 'D': said = "d"; break; case 'F': said = "f"; break; case 'B': if (shift) said = "B"; break; case '0': case VK_NUMPAD0: said = "0"; break;
            case VK_OEM_4: said = "["; break; case VK_OEM_6: said = "]"; break; case VK_OEM_PLUS: case VK_ADD: said = "="; break; case VK_OEM_MINUS: case VK_SUBTRACT: said = "-"; break;
          }
        }
        if (said.empty()) return S_OK;
        a->put_Handled(TRUE); say("{\"key\":" + quote(wstring(said.begin(), said.end())) + "}"); return S_OK; }), &t);
      p->view->add_PermissionRequested(call<ICoreWebView2PermissionRequestedEventHandler>([](ICoreWebView2 *, ICoreWebView2PermissionRequestedEventArgs *a) -> HRESULT { return a->put_State(COREWEBVIEW2_PERMISSION_STATE_DENY); }), &t);
      p->view->add_ProcessFailed(call<ICoreWebView2ProcessFailedEventHandler>([p](ICoreWebView2 *, ICoreWebView2ProcessFailedEventArgs *a) -> HRESULT {
        COREWEBVIEW2_PROCESS_FAILED_KIND k; a->get_ProcessFailedKind(&k); if (k == COREWEBVIEW2_PROCESS_FAILED_KIND_BROWSER_PROCESS_EXITED || k == COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_EXITED) say("{\"p\":" + std::to_string(p->n) + ",\"shut\":true}"); return S_OK; }), &t);
      // Pages the app opens unseen are silent; a website's in the Browser, and one shown to the person ("show"), are heard, as on Linux.
      ICoreWebView2_8 *v8 = as<ICoreWebView2_8>(p->view, IID_ICoreWebView2_8); if (v8) { v8->put_IsMuted(p->site || p->shown ? FALSE : TRUE); v8->Release(); }
      // What the shield tells from the page ("slshield:…"), as a Mac's message handler hears it.
      p->view->add_WebMessageReceived(call<ICoreWebView2WebMessageReceivedEventHandler>([p](ICoreWebView2 *, ICoreWebView2WebMessageReceivedEventArgs *a) -> HRESULT {
        LPWSTR m = nullptr; if (FAILED(a->TryGetWebMessageAsString(&m))) return S_OK; wstring w = take(m);
        if (w.rfind(L"slshield:", 0) == 0) say("{\"p\":" + std::to_string(p->n) + ",\"ask\":" + quote(w) + ",\"m\":\"GET\"}"); return S_OK; }), &t);
      // The app's script in each page and frame as it begins, before the page's own (the shield's, a video's watcher): given before the first page loads.
      if (watch.empty()) give();
      else if (FAILED(p->view->AddScriptToExecuteOnDocumentCreated(watch.c_str(), call<ICoreWebView2AddScriptToExecuteOnDocumentCreatedCompletedHandler>([give](HRESULT, LPCWSTR) -> HRESULT { give(); return S_OK; })))) give();
      return S_OK; });
    // Inside a private space: InPrivate, its cookies and storage kept apart from the person's and gone once its pages close.
    ICoreWebView2Environment10 *e10 = privately ? as<ICoreWebView2Environment10>(env, IID_ICoreWebView2Environment10) : nullptr;
    ICoreWebView2ControllerOptions *o = nullptr;
    if (e10 && SUCCEEDED(e10->CreateCoreWebView2ControllerOptions(&o)) && o) { o->put_IsInPrivateModeEnabled(TRUE); e10->CreateCoreWebView2ControllerWithOptions(p->window, o, made); o->Release(); }
    else env->CreateCoreWebView2Controller(p->window, made);
    if (e10) e10->Release();
  };
  if (env || failed) make(); else early.push_back(make);
}
static ICoreWebView2CookieManager *jar(Page *p) { ICoreWebView2_2 *v = as<ICoreWebView2_2>(p->view, IID_ICoreWebView2_2); ICoreWebView2CookieManager *m = nullptr; if (v) { v->get_CookieManager(&m); v->Release(); } return m; }

static void forget(long n, wstring site) {
  // The jar is had by way of a page: one that is there, or one for this.
  bool own = pages.empty(); if (own) open(-n);
  auto p = own ? pages[-n] : pages.begin()->second;
  p->when([=] {
    auto done = [=] { say("{\"n\":" + std::to_string(n) + ",\"r\":true}"); if (own) { auto q = pages[-n]; pages.erase(-n); q->gone = true; if (q->control) q->control->Close(); DestroyWindow(q->window); } };
    ICoreWebView2CookieManager *m = p->view ? jar(p.get()) : nullptr; if (!m) return done();
    m->GetCookies(nullptr, call<ICoreWebView2GetCookiesCompletedHandler>([=](HRESULT, ICoreWebView2CookieList *l) -> HRESULT {
      UINT c = 0; if (l) l->get_Count(&c);
      for (UINT i = 0; i < c; i++) { ICoreWebView2Cookie *k = nullptr; if (FAILED(l->GetValueAtIndex(i, &k)) || !k) continue; LPWSTR d = nullptr; k->get_Domain(&d); wstring w = lower(take(d)); if (!w.empty() && w[0] == L'.') w = w.substr(1);
        if (w == site || (w.size() > site.size() && w.compare(w.size() - site.size() - 1, wstring::npos, L"." + site) == 0)) m->DeleteCookie(k); k->Release(); }
      m->Release(); done(); return S_OK; }));
  });
}
static void heard(const Line &l) {
  auto str = [&](const char *k) { auto i = l.s.find(k); return i == l.s.end() ? wstring() : i->second; };
  auto num = [&](const char *k) { auto i = l.n.find(k); return i == l.n.end() ? 0L : i->second; };
  wstring op = str("op"); long n = num("n"), at = num("p");
  if (op == L"open") {
    auto fa = l.a.find("fany"), ft = l.a.find("fthird"), fp = l.a.find("fpages");
    if (fa != l.a.end() && !str("filters").empty()) {
      filterId = str("filters"); filterAny = fa->second; filterThird = ft == l.a.end() ? std::vector<wstring>() : ft->second; filterPages = fp == l.a.end() ? std::vector<wstring>() : fp->second;
      for (auto &h : filterAny) h = lower(h); for (auto &h : filterThird) h = lower(h); for (auto &h : filterPages) h = lower(h);
      std::sort(filterAny.begin(), filterAny.end()); std::sort(filterThird.begin(), filterThird.end()); std::sort(filterPages.begin(), filterPages.end());
    }
    auto b = l.a.find("block"); return open(at, str("watch"), b == l.a.end() ? std::vector<wstring>() : b->second, num("site") != 0, l.n.count("popups") ? num("popups") != 0 : true, str("filters"), num("private") != 0, l.n.count("shield") ? num("shield") != 0 : true);
  }
  if (op == L"forget") return forget(n, str("site"));
  if (op == L"inspectable") { inspectable = num("on") != 0; for (auto &kv : pages) { auto q = kv.second; q->when([q] { letInspect(*q); }); } return; }
  auto i = pages.find(at);
  if (i == pages.end()) { if (n) say("{\"n\":" + std::to_string(n) + ",\"r\":null}"); return; }
  auto p = i->second;
  if (op == L"load") {
    wstring url = str("url"); std::map<wstring, wstring> h; auto o = l.o.find("headers"); if (o != l.o.end()) h = o->second;
    p->when([=] {
      if (!p->view) { say("{\"p\":" + std::to_string(p->n) + ",\"shut\":true}"); return; }
      p->asked = true;
      if (!h.empty()) {
        ICoreWebView2Environment2 *e2 = as<ICoreWebView2Environment2>(env, IID_ICoreWebView2Environment2); ICoreWebView2_2 *v2 = as<ICoreWebView2_2>(p->view, IID_ICoreWebView2_2); ICoreWebView2WebResourceRequest *q = nullptr;
        wstring all; for (auto &x : h) all += x.first + L": " + x.second + L"\r\n";
        bool ok = e2 && v2 && SUCCEEDED(e2->CreateWebResourceRequest(url.c_str(), L"GET", nullptr, all.c_str(), &q)) && SUCCEEDED(v2->NavigateWithWebResourceRequest(q));
        if (q) q->Release(); if (e2) e2->Release(); if (v2) v2->Release();
        if (ok) return;
      }
      p->view->Navigate(url.c_str());
    });
  } else if (op == L"eval") {
    wstring js = str("js");
    p->when([=] { if (!p->view) { say("{\"n\":" + std::to_string(n) + ",\"r\":null}"); return; } p->view->ExecuteScript(js.c_str(), call<ICoreWebView2ExecuteScriptCompletedHandler>([n](HRESULT r, LPCWSTR x) -> HRESULT { say("{\"n\":" + std::to_string(n) + ",\"r\":" + (SUCCEEDED(r) && x ? quote(x) : string("null")) + "}"); return S_OK; })); });
  } else if (op == L"pip") {
    // Picture in picture asks for a person's press: run as DevTools runs what is typed in its console, as one.
    wstring js = str("js");
    p->when([=] { if (!p->view) { say("{\"n\":" + std::to_string(n) + ",\"r\":null}"); return; }
      wstring params = wide("{\"expression\":" + quote(js) + ",\"userGesture\":true,\"returnByValue\":true}");
      p->view->CallDevToolsProtocolMethod(L"Runtime.evaluate", params.c_str(), call<ICoreWebView2CallDevToolsProtocolMethodCompletedHandler>([n](HRESULT r, LPCWSTR x) -> HRESULT { say("{\"n\":" + std::to_string(n) + ",\"r\":" + (SUCCEEDED(r) && x ? quote(x) : string("null")) + "}"); return S_OK; })); });
  } else if (op == L"inspect") { p->when([p] { if (p->view && inspectable) p->view->OpenDevToolsWindow(); });
  } else if (op == L"cookies") {
    wstring url = str("url");
    p->when([=] {
      ICoreWebView2CookieManager *m = p->view ? jar(p.get()) : nullptr; if (!m) { say("{\"n\":" + std::to_string(n) + ",\"r\":{}}"); return; }
      m->GetCookies(url.c_str(), call<ICoreWebView2GetCookiesCompletedHandler>([n, m](HRESULT, ICoreWebView2CookieList *l) -> HRESULT {
        string o; UINT c = 0; if (l) l->get_Count(&c);
        for (UINT i = 0; i < c; i++) { ICoreWebView2Cookie *k = nullptr; if (FAILED(l->GetValueAtIndex(i, &k)) || !k) continue; LPWSTR a = nullptr, b = nullptr; k->get_Name(&a); k->get_Value(&b); if (!o.empty()) o += ","; o += quote(take(a)) + ":" + quote(take(b)); k->Release(); }
        m->Release(); say("{\"n\":" + std::to_string(n) + ",\"r\":{" + o + "}}"); return S_OK; }));
    });
  } else if (op == L"agent") {
    wstring a = str("name");
    p->when([=] { if (!p->view) return; ICoreWebView2Settings *s = nullptr; p->view->get_Settings(&s); ICoreWebView2Settings2 *s2 = as<ICoreWebView2Settings2>(s, IID_ICoreWebView2Settings2); if (s2) { s2->put_UserAgent(a.c_str()); s2->Release(); } if (s) s->Release(); });
  } else if (op == L"stop") p->stopAt = str("at");
  else if (op == L"strict") { auto s = l.a.find("sites"); strictSites = s == l.a.end() ? std::vector<wstring>() : s->second; std::sort(strictSites.begin(), strictSites.end()); }
  else if (op == L"popups") p->popups = num("on") != 0;
  else if (op == L"shield") p->shielded = num("on") != 0;
  else if (op == L"show") {
    p->shown = true; SetWindowTextW(p->window, str("title").c_str());
    SetWindowLongPtrW(p->window, GWL_EXSTYLE, WS_EX_APPWINDOW);
    RECT r; SystemParametersInfoW(SPI_GETWORKAREA, 0, &r, 0); UINT d = GetDpiForWindow(p->window); int w = std::min<int>(MulDiv(1000, d, 96), (int)(r.right - r.left)), h = std::min<int>(MulDiv(760, d, 96), (int)(r.bottom - r.top));
    SetWindowPos(p->window, HWND_TOP, r.left + (r.right - r.left - w) / 2, r.top + (r.bottom - r.top - h) / 2, w, h, SWP_SHOWWINDOW | SWP_FRAMECHANGED);
    // Windows lets it come to the front as the one typed into last.
    INPUT k[2] = {}; k[0].type = k[1].type = INPUT_KEYBOARD; k[0].ki.wVk = k[1].ki.wVk = VK_F24; k[1].ki.dwFlags = KEYEVENTF_KEYUP; SendInput(2, k, sizeof(INPUT));
    SetForegroundWindow(p->window);
    p->when([=] {
      if (p->control) { p->fit(); p->control->MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC); }
      if (p->view) { ICoreWebView2_8 *v8 = as<ICoreWebView2_8>(p->view, IID_ICoreWebView2_8); if (v8) { v8->put_IsMuted(FALSE); v8->Release(); } }
    });
  } else if (op == L"hidden") { bool on = num("on") != 0; if (p->shown) ShowWindow(p->window, on ? SW_HIDE : SW_SHOWNA); }
  else if (op == L"mirror") { auto w = l.d.find("w"), h = l.d.find("h"); double pw = w == l.d.end() ? 980 : w->second, ph = h == l.d.end() ? 720 : h->second; p->when([=] { mirror(p, pw, ph); }); }
  else if (op == L"pointer") { wstring kind = str("kind"); double x = l.d.count("x") ? l.d.at("x") : 0, y = l.d.count("y") ? l.d.at("y") : 0; p->when([=] { pointer(*p, kind, x, y); }); }
  else if (op == L"scroll") {
    auto d = [&](const char *k) { auto i = l.d.find(k); return std::to_wstring(i == l.d.end() ? 0.0 : i->second); };
    // The nearest part under the pointer that scrolls, else the page.
    wstring js = L"(function(){var e=document.elementFromPoint(" + d("x") + L"," + d("y") + L");while(e&&e!==document.body&&e!==document.documentElement&&!(e.scrollHeight>e.clientHeight&&/(auto|scroll)/.test(getComputedStyle(e).overflowY)))e=e.parentElement;(e&&e!==document.body&&e!==document.documentElement?e:window).scrollBy(" + d("dx") + L"," + d("dy") + L")})()";
    p->when([=] { if (p->view) p->view->ExecuteScript(js.c_str(), nullptr); });
  } else if (op == L"close") { pages.erase(at); p->gone = true; p->mirrored = false; KillTimer(p->window, 1); SetWindowLongPtrW(p->window, GWLP_USERDATA, 0); if (p->control) { p->control->Close(); p->control->Release(); p->control = nullptr; } if (p->view) { p->view->Release(); p->view = nullptr; } DestroyWindow(p->window); p->dead = true; auto all = std::move(p->early); for (auto &f : all) f(); }
}

static DWORD mainThread;
static DWORD WINAPI reads(void *) {
  string have; char b[8192]; DWORD n;
  while (ReadFile(GetStdHandle(STD_INPUT_HANDLE), b, sizeof b, &n, nullptr) && n) {
    have.append(b, n);
    for (size_t e; (e = have.find('\n')) != string::npos;) { PostThreadMessageW(mainThread, WM_APP, 0, (LPARAM) new string(have.substr(0, e))); have.erase(0, e + 1); }
  }
  PostThreadMessageW(mainThread, WM_QUIT, 0, 0); return 0;
}
int WINAPI wWinMain(HINSTANCE self, HINSTANCE, LPWSTR, int) {
  SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
  InitializeCriticalSection(&outLock); mainThread = GetCurrentThreadId();
  MSG first; PeekMessageW(&first, nullptr, WM_USER, WM_USER, PM_NOREMOVE);
  CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
  WNDCLASSW c = {}; c.lpfnWndProc = proc; c.hInstance = self; c.lpszClassName = L"StreamLahWeb"; c.hCursor = LoadCursorW(nullptr, (LPCWSTR)IDC_ARROW); c.hbrBackground = (HBRUSH)(COLOR_WINDOW + 1); RegisterClassW(&c);
  int count = 0; LPWSTR *args = CommandLineToArgvW(GetCommandLineW(), &count); wstring data = count > 1 ? args[1] : L"";
  CreateThread(nullptr, 0, reads, nullptr, 0, nullptr);
  wchar_t here[MAX_PATH]; GetModuleFileNameW(nullptr, here, MAX_PATH); PathRemoveFileSpecW(here);
  HMODULE lib = LoadLibraryW((wstring(here) + L"\\WebView2Loader.dll").c_str());
  typedef HRESULT(STDMETHODCALLTYPE * Make)(PCWSTR, PCWSTR, ICoreWebView2EnvironmentOptions *, ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler *);
  auto make = lib ? (Make)(void *)GetProcAddress(lib, "CreateCoreWebView2EnvironmentWithOptions") : nullptr;
  // Off every screen, Windows counts its windows as covered and the browser then tells their pages they are hidden,
  // stopping their animation frames: a countdown drawn by them (IDLIX's picture advert before its check) never ends.
  // A page here runs as one in view does, whether or not anyone sees it.
  // The app's own arguments (its proxy) are kept beside these.
  wstring more = L"--disable-features=CalculateNativeWinOcclusion --disable-backgrounding-occluded-windows --disable-renderer-backgrounding";
  wchar_t had[4096] = {}; DWORD got = GetEnvironmentVariableW(L"WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS", had, 4096);
  if (got > 0 && got < 4096) more = wstring(had) + L" " + more;
  SetEnvironmentVariableW(L"WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS", more.c_str());
  auto go = [](ICoreWebView2Environment *e) { if (e) { e->AddRef(); env = e; } else failed = true; auto all = std::move(early); early.clear(); for (auto &f : all) f(); };
  if (!make || FAILED(make(nullptr, data.c_str(), nullptr, call<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>([go](HRESULT, ICoreWebView2Environment *e) -> HRESULT { go(e); return S_OK; })))) go(nullptr);
  MSG m;
  while (GetMessageW(&m, nullptr, 0, 0) > 0) {
    if (m.message == WM_APP && !m.hwnd) { std::unique_ptr<string> t((string *)m.lParam); Line l; if (Parser(*t).line(l)) heard(l); continue; }
    TranslateMessage(&m); DispatchMessageW(&m);
  }
  for (auto &p : pages) if (p.second->control) p.second->control->Close();
  return 0;
}
