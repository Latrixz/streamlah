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

// What the app says: an object of words, numbers and one object of words.
struct Line { std::map<string, wstring> s; std::map<string, long> n; std::map<string, double> d; std::map<string, std::map<wstring, wstring>> o; };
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
CALLBACK_OF(ICoreWebView2PermissionRequestedEventHandler, (ICoreWebView2 *a, ICoreWebView2PermissionRequestedEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2ProcessFailedEventHandler, (ICoreWebView2 *a, ICoreWebView2ProcessFailedEventArgs *b), (a, b))
CALLBACK_OF(ICoreWebView2ExecuteScriptCompletedHandler, (HRESULT a, LPCWSTR b), (a, b))
CALLBACK_OF(ICoreWebView2GetCookiesCompletedHandler, (HRESULT a, ICoreWebView2CookieList *b), (a, b))
CALLBACK_OF(ICoreWebView2CapturePreviewCompletedHandler, (HRESULT a), (a))
template <class I, class F> static I *call(F f) { return new Call<I>(f); }
template <class T> static T *as(IUnknown *u, REFIID id) { T *o = nullptr; if (u) u->QueryInterface(id, (void **)&o); return o; }
static wstring take(LPWSTR p) { wstring w = p ? p : L""; CoTaskMemFree(p); return w; }
static wstring lower(wstring s) { for (auto &c : s) c = towlower(c); return s; }

static ICoreWebView2Environment *env = nullptr;
static bool failed = false;
static std::vector<std::function<void()>> early;

struct Page {
  long n; HWND window = nullptr; ICoreWebView2Controller *control = nullptr; ICoreWebView2 *view = nullptr; wstring stopAt; bool shown = false, gone = false, dead = false;
  // Drawn in StreamLah's window: its pictures sent there as they change, while this runs.
  bool mirrored = false, capturing = false; string lastFrame;
  std::vector<std::function<void()>> early;
  void when(std::function<void()> f) { if (dead) f(); else if (view) f(); else early.push_back(f); }
  void fit() { if (!control) return; RECT r; GetClientRect(window, &r); control->put_Bounds(r); }
};
static std::map<long, std::shared_ptr<Page>> pages;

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
static bool under(const wstring &u, const wstring &at) { return !at.empty() && u.rfind(at, 0) == 0 && (u.size() == at.size() || u[at.size()] == L'/' || u[at.size()] == L'?' || u[at.size()] == L'#'); }

static void open(long n) {
  auto p = std::make_shared<Page>(); p->n = n; pages[n] = p;
  // Drawn, so that it runs as a page in view does, but nowhere to be seen.
  p->window = CreateWindowExW(WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE, L"StreamLahWeb", L"StreamLah", WS_OVERLAPPEDWINDOW, -20000, -20000, 1000, 760, nullptr, nullptr, GetModuleHandleW(nullptr), nullptr);
  SetWindowLongPtrW(p->window, GWLP_USERDATA, (LONG_PTR)p.get());
  ShowWindow(p->window, SW_SHOWNOACTIVATE);
  auto make = [p] {
    auto give = [p] { p->dead = !p->view; auto all = std::move(p->early); p->early.clear(); for (auto &f : all) f(); };
    if (!env) { give(); return; }
    env->CreateCoreWebView2Controller(p->window, call<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>([p, give](HRESULT r, ICoreWebView2Controller *c) -> HRESULT {
      if (FAILED(r) || !c || p->gone) { if (c) c->Close(); give(); return S_OK; }
      c->AddRef(); p->control = c; c->get_CoreWebView2(&p->view); p->fit();
      EventRegistrationToken t;
      ICoreWebView2Settings *s = nullptr; p->view->get_Settings(&s);
      if (s) { s->put_AreDefaultScriptDialogsEnabled(FALSE); s->put_AreDevToolsEnabled(FALSE); s->put_IsStatusBarEnabled(FALSE); s->Release(); }
      p->view->add_NavigationStarting(call<ICoreWebView2NavigationStartingEventHandler>([p](ICoreWebView2 *, ICoreWebView2NavigationStartingEventArgs *a) -> HRESULT {
        LPWSTR u = nullptr; a->get_Uri(&u); wstring w = take(u);
        if (under(w, p->stopAt) || !(w.rfind(L"http", 0) == 0 || w.rfind(L"about:", 0) == 0 || w.rfind(L"blob:", 0) == 0 || w.rfind(L"data:", 0) == 0)) a->put_Cancel(TRUE);
        say("{\"p\":" + std::to_string(p->n) + ",\"go\":" + quote(w) + "}"); return S_OK; }), &t);
      p->view->add_WebResourceRequested(call<ICoreWebView2WebResourceRequestedEventHandler>([p](ICoreWebView2 *, ICoreWebView2WebResourceRequestedEventArgs *a) -> HRESULT {
        ICoreWebView2WebResourceRequest *q = nullptr; a->get_Request(&q); if (!q) return S_OK;
        LPWSTR u = nullptr, m = nullptr; q->get_Uri(&u); q->get_Method(&m); wstring w = take(u), k = take(m); q->Release();
        say("{\"p\":" + std::to_string(p->n) + ",\"ask\":" + quote(w) + ",\"m\":" + quote(k) + "}"); return S_OK; }), &t);
      ICoreWebView2_22 *v22 = as<ICoreWebView2_22>(p->view, IID_ICoreWebView2_22);
      if (v22) { v22->AddWebResourceRequestedFilterWithRequestSourceKinds(L"*", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL, COREWEBVIEW2_WEB_RESOURCE_REQUEST_SOURCE_KINDS_ALL); v22->Release(); }
      else p->view->AddWebResourceRequestedFilter(L"*", COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL);
      p->view->add_NewWindowRequested(call<ICoreWebView2NewWindowRequestedEventHandler>([p](ICoreWebView2 *v, ICoreWebView2NewWindowRequestedEventArgs *a) -> HRESULT {
        a->put_Handled(TRUE); BOOL mine = FALSE; a->get_IsUserInitiated(&mine); LPWSTR u = nullptr; a->get_Uri(&u); wstring w = take(u); if (p->shown && mine) v->Navigate(w.c_str()); return S_OK; }), &t);
      p->view->add_PermissionRequested(call<ICoreWebView2PermissionRequestedEventHandler>([](ICoreWebView2 *, ICoreWebView2PermissionRequestedEventArgs *a) -> HRESULT { return a->put_State(COREWEBVIEW2_PERMISSION_STATE_DENY); }), &t);
      p->view->add_ProcessFailed(call<ICoreWebView2ProcessFailedEventHandler>([p](ICoreWebView2 *, ICoreWebView2ProcessFailedEventArgs *a) -> HRESULT {
        COREWEBVIEW2_PROCESS_FAILED_KIND k; a->get_ProcessFailedKind(&k); if (k == COREWEBVIEW2_PROCESS_FAILED_KIND_BROWSER_PROCESS_EXITED || k == COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_EXITED) say("{\"p\":" + std::to_string(p->n) + ",\"shut\":true}"); return S_OK; }), &t);
      ICoreWebView2_8 *v8 = as<ICoreWebView2_8>(p->view, IID_ICoreWebView2_8); if (v8) { v8->put_IsMuted(TRUE); v8->Release(); }
      give(); return S_OK; }));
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
  if (op == L"open") return open(at);
  if (op == L"forget") return forget(n, str("site"));
  auto i = pages.find(at);
  if (i == pages.end()) { if (n) say("{\"n\":" + std::to_string(n) + ",\"r\":null}"); return; }
  auto p = i->second;
  if (op == L"load") {
    wstring url = str("url"); std::map<wstring, wstring> h; auto o = l.o.find("headers"); if (o != l.o.end()) h = o->second;
    p->when([=] {
      if (!p->view) { say("{\"p\":" + std::to_string(p->n) + ",\"shut\":true}"); return; }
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
  else if (op == L"show") {
    p->shown = true; SetWindowTextW(p->window, str("title").c_str());
    SetWindowLongPtrW(p->window, GWL_EXSTYLE, WS_EX_APPWINDOW);
    RECT r; SystemParametersInfoW(SPI_GETWORKAREA, 0, &r, 0); UINT d = GetDpiForWindow(p->window); int w = std::min<int>(MulDiv(1000, d, 96), (int)(r.right - r.left)), h = std::min<int>(MulDiv(760, d, 96), (int)(r.bottom - r.top));
    SetWindowPos(p->window, HWND_TOP, r.left + (r.right - r.left - w) / 2, r.top + (r.bottom - r.top - h) / 2, w, h, SWP_SHOWWINDOW | SWP_FRAMECHANGED);
    // Windows lets it come to the front as the one typed into last.
    INPUT k[2] = {}; k[0].type = k[1].type = INPUT_KEYBOARD; k[0].ki.wVk = k[1].ki.wVk = VK_F24; k[1].ki.dwFlags = KEYEVENTF_KEYUP; SendInput(2, k, sizeof(INPUT));
    SetForegroundWindow(p->window);
    p->when([=] { if (p->control) { p->fit(); p->control->MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC); } });
  } else if (op == L"mirror") { auto w = l.d.find("w"), h = l.d.find("h"); double pw = w == l.d.end() ? 980 : w->second, ph = h == l.d.end() ? 720 : h->second; p->when([=] { mirror(p, pw, ph); }); }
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
