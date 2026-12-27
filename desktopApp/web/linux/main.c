// StreamLah's pages on Linux: WebKitGTK in a process of its own, told what to do line by line (JSON) and ending with the app.
// The system's own WebKitGTK (4.1): where it lacks that, this doesn't start and the app says what to install.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <math.h>
#include <string.h>
#include <gio/gunixinputstream.h>
#include <gtk/gtk.h>
#include <jsc/jsc.h>
#include <webkit2/webkit2.h>

// ---- What is said to the app: one line of JSON each. ----
static void put(GString *o, const char *s) {
  char *v = g_utf8_make_valid(s ? s : "", -1);
  g_string_append_c(o, '"');
  for (const unsigned char *c = (const unsigned char *)v; *c; c++) {
    if (*c == '"' || *c == '\\') { g_string_append_c(o, '\\'); g_string_append_c(o, *c); }
    else if (*c < 32) g_string_append_printf(o, "\\u%04x", *c);
    else g_string_append_c(o, *c);
  }
  g_string_append_c(o, '"'); g_free(v);
}
static void sayLine(GString *o) { g_string_append_c(o, '\n'); fwrite(o->str, 1, o->len, stdout); fflush(stdout); g_string_free(o, TRUE); }
/** {"p":n,"k":"v"} and, where there is a second, its key and word too. */
static void sayPage(int p, const char *k, const char *v, const char *k2, const char *v2) {
  GString *o = g_string_new(NULL); g_string_append_printf(o, "{\"p\":%d,", p);
  put(o, k); g_string_append_c(o, ':'); put(o, v);
  if (k2) { g_string_append_c(o, ','); put(o, k2); g_string_append_c(o, ':'); put(o, v2); }
  g_string_append_c(o, '}'); sayLine(o);
}
static void sayFlag(int p, const char *k) { GString *o = g_string_new(NULL); g_string_append_printf(o, "{\"p\":%d,\"%s\":true}", p, k); sayLine(o); }
/** The answer to question [n]: [json] as it is. */
static void answer(int n, const char *json) { GString *o = g_string_new(NULL); g_string_append_printf(o, "{\"n\":%d,\"r\":%s}", n, json); sayLine(o); }

// ---- What the app says, read by JavaScriptCore (it comes with WebKitGTK). ----
static JSCContext *js;
static JSCValue *has(JSCValue *o, const char *k) { JSCValue *v = jsc_value_object_get_property(o, k); if (v && (jsc_value_is_undefined(v) || jsc_value_is_null(v))) g_clear_object(&v); return v; }
static char *str(JSCValue *o, const char *k) { JSCValue *v = has(o, k); if (!v) return NULL; char *s = jsc_value_to_string(v); g_object_unref(v); return s; }
static double num(JSCValue *o, const char *k, double none) { JSCValue *v = has(o, k); if (!v) return none; double d = jsc_value_to_double(v); g_object_unref(v); return isnan(d) ? none : d; }
static gboolean flag(JSCValue *o, const char *k, gboolean none) { JSCValue *v = has(o, k); if (!v) return none; gboolean b = jsc_value_to_boolean(v); g_object_unref(v); return b; }
/** A list of words as a set, in small letters; NULL where there is none. */
static GHashTable *set(JSCValue *o, const char *k) {
  JSCValue *a = has(o, k); if (!a) return NULL;
  GHashTable *t = g_hash_table_new_full(g_str_hash, g_str_equal, g_free, NULL);
  JSCValue *all = jsc_value_object_invoke_method(a, "join", G_TYPE_STRING, "\n", G_TYPE_NONE); char *s = jsc_value_to_string(all);
  char **l = g_strsplit(s, "\n", -1); for (char **i = l; *i; i++) if (**i) g_hash_table_add(t, g_ascii_strdown(*i, -1));
  g_strfreev(l); g_free(s); g_object_unref(all); g_object_unref(a); return t;
}

// ---- Addresses. ----
/** The server of an address, in small letters ("" where it has none). */
static char *hostOf(const char *u) { GUri *g = u ? g_uri_parse(u, G_URI_FLAGS_PARSE_RELAXED | G_URI_FLAGS_ENCODED, NULL) : NULL; const char *h = g ? g_uri_get_host(g) : NULL; char *r = g_ascii_strdown(h ? h : "", -1); if (g) g_uri_unref(g); return r; }
static const char *siteOf(const char *h) { const char *a = strrchr(h, '.'); if (!a || a == h) return h; const char *b = g_strrstr_len(h, a - h, "."); return b ? b + 1 : h; }
/** [h] or a server above it is in [t]. */
static gboolean listed(GHashTable *t, const char *h) {
  if (!t) return FALSE;
  for (;;) { if (g_hash_table_contains(t, h)) return TRUE; const char *d = strchr(h, '.'); if (!d || !strchr(d + 1, '.')) return FALSE; h = d + 1; }
}
static gboolean web(const char *u) { return g_str_has_prefix(u, "http"); }

// ---- The pages. ----
typedef struct {
  int n; WebKitWebView *view; WebKitUserContentManager *content;
  /** Where it is drawn: nowhere to be seen at first (a window off every screen), then a window of its own. */
  GtkWidget *off, *window;
  char *stopAt; char *at; /* the server of the page it shows */ char *title;
  gboolean site, popups, filtered, shielded, closing;
  /** What the page's load now was begun by: the app ([asked]) or the person ([mayGoTo], where to): then it may go to another site ([mayGo]). */
  gboolean asked, mayGo; char *mayGoTo;
  /** The address last let: a load that begins is of it (WebKitGTK still says the page before then). */
  char *last;
  GHashTable *blocked; char *blockList;
  guint mirror; gsize lastSize; guint lastFrame; gboolean capturing;
} Page;
static GHashTable *pages; // n → Page
static char *dataDir;
static WebKitWebContext *common, *apart;
static gboolean inspectable, sandboxed;
/** The filter lists' servers (EasyList's, EasyPrivacy's), as the app last gave them. */
static char *filterId; static GHashTable *filterAny, *filterThird, *filterPages; static JSCValue *filterRulesOf;
/** Still there: what comes back from WebKit later finds its page by its number, never by a pointer. */
static Page *there(int n) { return g_hash_table_lookup(pages, GINT_TO_POINTER(n)); }
/** The sites whose pages may not send themselves to another ("strict"): those added as sources. Any other's go where they like. */
static GHashTable *strictSites;
static gboolean isAd(Page *p, const char *h) { return p->shielded && (listed(p->blocked, h) || (p->filtered && filterPages && listed(filterPages, h))); }

// ---- Requests to ad servers never made: WebKit's own rules, compiled once and kept by their names. ----
static WebKitUserContentFilterStore *store;
static GHashTable *rules; // name → WebKitUserContentFilter
static GHashTable *waitingFor; // name → GArray of page numbers
/** Makes WebKit's rules of a list of servers, [third] those only stopped on another's site. */
static const char *MAKE = "(function(hosts, third){return JSON.stringify(hosts.map(function(h,i){return {trigger:Object.assign({'url-filter':'^https?://([^/]*\\\\.)?'+h.replace(/\\./g,'\\\\.')+'[:/]'},third?{'load-type':['third-party']}:{}),action:{type:'block'}}}))})";
typedef struct { char *name; char *json; } Ask;
static void given(const char *name, WebKitUserContentFilter *f) {
  GArray *w = g_hash_table_lookup(waitingFor, name);
  if (f) g_hash_table_insert(rules, g_strdup(name), webkit_user_content_filter_ref(f));
  if (w && f) for (guint i = 0; i < w->len; i++) { Page *p = there(g_array_index(w, int, i)); if (p && p->shielded) webkit_user_content_manager_add_filter(p->content, f); }
  g_hash_table_remove(waitingFor, name);
}
static void saved(GObject *s, GAsyncResult *r, gpointer d) {
  Ask *a = d; GError *e = NULL; WebKitUserContentFilter *f = webkit_user_content_filter_store_save_finish(WEBKIT_USER_CONTENT_FILTER_STORE(s), r, &e);
  if (e) { g_printerr("rules %s: %s\n", a->name, e->message); g_error_free(e); }
  given(a->name, f); if (f) webkit_user_content_filter_unref(f); g_free(a->name); g_free(a->json); g_free(a);
}
static void looked(GObject *s, GAsyncResult *r, gpointer d) {
  Ask *a = d; WebKitUserContentFilter *f = webkit_user_content_filter_store_load_finish(WEBKIT_USER_CONTENT_FILTER_STORE(s), r, NULL);
  if (f) { given(a->name, f); webkit_user_content_filter_unref(f); g_free(a->name); g_free(a->json); g_free(a); return; }
  GBytes *b = g_bytes_new(a->json, strlen(a->json));
  webkit_user_content_filter_store_save(store, a->name, b, NULL, saved, a); g_bytes_unref(b);
}
/** [name]'s rules for page [p]: those there, else kept from before, else made of [json] (taken). */
static void rule(Page *p, const char *name, char *json) {
  WebKitUserContentFilter *f = g_hash_table_lookup(rules, name);
  if (f) { webkit_user_content_manager_add_filter(p->content, f); g_free(json); return; }
  GArray *w = g_hash_table_lookup(waitingFor, name);
  if (w) { g_array_append_val(w, p->n); g_free(json); return; }
  w = g_array_new(FALSE, FALSE, sizeof(int)); g_array_append_val(w, p->n); g_hash_table_insert(waitingFor, g_strdup(name), w);
  Ask *a = g_new0(Ask, 1); a->name = g_strdup(name); a->json = json;
  webkit_user_content_filter_store_load(store, name, NULL, looked, a);
}
static void dropOld(GObject *s, GAsyncResult *r, gpointer d) {
  char **l = webkit_user_content_filter_store_fetch_identifiers_finish(WEBKIT_USER_CONTENT_FILTER_STORE(s), r); char *mine = d;
  for (char **i = l; i && *i; i++) if (g_str_has_prefix(*i, "filters-") && !g_str_has_prefix(*i, mine)) webkit_user_content_filter_store_remove(store, *i, NULL, NULL, NULL);
  g_strfreev(l); g_free(mine);
}
static void shield(Page *p) {
  if (!p->shielded) { webkit_user_content_manager_remove_all_filters(p->content); return; }
  if (p->blockList && *p->blockList) {
    char *sum = g_compute_checksum_for_string(G_CHECKSUM_SHA256, p->blockList, -1), *name = g_strdup_printf("ads-%.16s", sum);
    rule(p, name, g_strdup(p->blockList)); g_free(name); g_free(sum);
  }
  if (p->filtered && filterRulesOf) for (int i = 0; i < (int)num(filterRulesOf, "length", 0); i++) {
    JSCValue *v = jsc_value_object_get_property_at_index(filterRulesOf, i);
    char *name = g_strdup_printf("filters-%s-%d", filterId, i); for (char *c = name; *c; c++) if (!g_ascii_isalnum(*c) && *c != '-') *c = '-';
    rule(p, name, jsc_value_to_string(v)); g_free(name); g_object_unref(v);
  }
}

// ---- Its window. ----
static void openInspector(Page *p) { if (inspectable) webkit_web_inspector_show(webkit_web_view_get_inspector(p->view)); }
/** A browser's keys pressed in the page (Ctrl+T, Ctrl+W, Ctrl+Tab, Alt+Left…): told to the app, whose Browser does them, as Windows' are. */
static gboolean pressedKey(GtkWidget *w, GdkEventKey *e, gpointer d) {
  Page *p = there(GPOINTER_TO_INT(d)); if (!p) return FALSE;
  guint mods = e->state & gtk_accelerator_get_default_mod_mask(), k = gdk_keyval_to_lower(e->keyval);
  // On a keyboard of other letters (Cyrillic, Arabic), the key as its first layout has it.
  if (k > 0x7f && k < 0xfd00) { guint o = 0; if (gdk_keymap_translate_keyboard_state(gdk_keymap_get_for_display(gdk_display_get_default()), e->hardware_keycode, 0, 0, &o, NULL, NULL, NULL)) k = gdk_keyval_to_lower(o); }
  gboolean ctrl = mods & GDK_CONTROL_MASK, shift = mods & GDK_SHIFT_MASK, alt = mods & GDK_MOD1_MASK;
  if (inspectable && ((k == GDK_KEY_F12 && !mods) || (ctrl && shift && !alt && k == GDK_KEY_i))) { openInspector(p); return TRUE; }
  if (!p->site) { if ((k == GDK_KEY_F5 && !mods) || (ctrl && !alt && !shift && k == GDK_KEY_r)) { webkit_web_view_reload(p->view); return TRUE; } return FALSE; }
  char one[2] = {0, 0}; const char *said = NULL;
  if (ctrl && (k == GDK_KEY_Tab || k == GDK_KEY_ISO_Left_Tab)) said = shift || k == GDK_KEY_ISO_Left_Tab ? "tab<" : "tab";
  else if (ctrl && !alt && (k == GDK_KEY_Page_Down || k == GDK_KEY_Page_Up)) said = k == GDK_KEY_Page_Up ? "tab<" : "tab";
  else if (alt && !ctrl && (k == GDK_KEY_Left || k == GDK_KEY_Right)) said = k == GDK_KEY_Left ? "[" : "]";
  else if (!mods && k == GDK_KEY_F5) said = "r";
  else if (!mods && k == GDK_KEY_F6) said = "f6";
  else if (ctrl && alt && !shift && k == GDK_KEY_p) said = "pip";
  else if (ctrl && !alt) {
    if (k >= GDK_KEY_1 && k <= GDK_KEY_9) { one[0] = (char)k; said = one; }
    else switch (k) {
      case GDK_KEY_t: said = shift ? "T" : "t"; break; case GDK_KEY_w: said = "w"; break; case GDK_KEY_r: said = "r"; break; case GDK_KEY_l: said = "l"; break;
      case GDK_KEY_d: said = "d"; break; case GDK_KEY_f: said = "f"; break; case GDK_KEY_b: if (shift) said = "B"; break;
      case GDK_KEY_0: case GDK_KEY_KP_0: said = "0"; break; case GDK_KEY_bracketleft: said = "["; break; case GDK_KEY_bracketright: said = "]"; break;
      case GDK_KEY_equal: case GDK_KEY_plus: case GDK_KEY_KP_Add: said = "="; break; case GDK_KEY_minus: case GDK_KEY_KP_Subtract: said = "-"; break;
    }
  }
  if (!said) return FALSE;
  GString *o = g_string_new("{\"key\":"); put(o, said); g_string_append_c(o, '}'); sayLine(o); return TRUE;
}
static gboolean pressedMouse(GtkWidget *w, GdkEventButton *e, gpointer d) {
  Page *p = there(GPOINTER_TO_INT(d)); if (!p || e->type != GDK_BUTTON_PRESS || !p->window) return FALSE;
  sayFlag(p->n, "pressed");
  // A mouse's side buttons go back and forward.
  if (e->button == 8) { webkit_web_view_go_back(p->view); return TRUE; }
  if (e->button == 9) { webkit_web_view_go_forward(p->view); return TRUE; }
  return FALSE;
}
static gboolean shut(GtkWidget *w, GdkEvent *e, gpointer d) { Page *p = there(GPOINTER_TO_INT(d)); if (p && !p->closing) sayFlag(p->n, "shut"); gtk_widget_hide(w); return TRUE; }
static void move(Page *p, GtkWidget *to) {
  GtkWidget *v = GTK_WIDGET(p->view), *from = gtk_widget_get_parent(v);
  g_object_ref(v); if (from) gtk_container_remove(GTK_CONTAINER(from), v); gtk_container_add(GTK_CONTAINER(to), v); g_object_unref(v);
}
static void stopMirror(Page *p) { if (p->mirror) { g_source_remove(p->mirror); p->mirror = 0; } }
static void show(Page *p, const char *title) {
  if (!p->window) {
    stopMirror(p);
    p->window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    GdkRectangle r = {0, 0, 1000, 760}; GdkMonitor *m = gdk_display_get_primary_monitor(gdk_display_get_default()); if (!m) m = gdk_display_get_monitor(gdk_display_get_default(), 0); if (m) gdk_monitor_get_workarea(m, &r);
    gtk_window_set_default_size(GTK_WINDOW(p->window), MIN(1000, r.width), MIN(760, r.height)); gtk_window_set_position(GTK_WINDOW(p->window), GTK_WIN_POS_CENTER);
    g_signal_connect(p->window, "delete-event", G_CALLBACK(shut), GINT_TO_POINTER(p->n));
    g_signal_connect(p->window, "key-press-event", G_CALLBACK(pressedKey), GINT_TO_POINTER(p->n));
    move(p, p->window);
    gtk_widget_destroy(p->off); p->off = NULL;
    webkit_web_view_set_is_muted(p->view, FALSE);
  }
  gtk_window_set_title(GTK_WINDOW(p->window), title ? title : "Streamlah");
  gtk_widget_show_all(p->window); gtk_window_present(GTK_WINDOW(p->window)); gtk_widget_grab_focus(GTK_WIDGET(p->view));
}

// ---- Drawn in StreamLah's window: its pictures sent there as they change, the person's pointer sent here. ----
static void pictured(GObject *v, GAsyncResult *r, gpointer d) {
  cairo_surface_t *s = webkit_web_view_get_snapshot_finish(WEBKIT_WEB_VIEW(v), r, NULL); Page *p = there(GPOINTER_TO_INT(d));
  if (p) p->capturing = FALSE;
  if (p && p->mirror && s && cairo_image_surface_get_width(s) > 0) {
    GdkPixbuf *b = gdk_pixbuf_get_from_surface(s, 0, 0, cairo_image_surface_get_width(s), cairo_image_surface_get_height(s)); char *j = NULL; gsize n = 0;
    if (b && gdk_pixbuf_save_to_buffer(b, &j, &n, "jpeg", NULL, "quality", "80", NULL)) {
      GBytes *y = g_bytes_new_static(j, n); guint h = g_bytes_hash(y); g_bytes_unref(y);
      if (n != p->lastSize || h != p->lastFrame) { p->lastSize = n; p->lastFrame = h; char *t = g_base64_encode((guchar *)j, n); sayPage(p->n, "frame", t, NULL, NULL); g_free(t); }
    }
    g_free(j); if (b) g_object_unref(b);
  }
  if (s) cairo_surface_destroy(s);
}
static gboolean frame(gpointer d) {
  Page *p = there(GPOINTER_TO_INT(d)); if (!p) return G_SOURCE_REMOVE;
  if (!p->capturing) { p->capturing = TRUE; webkit_web_view_get_snapshot(p->view, WEBKIT_SNAPSHOT_REGION_VISIBLE, WEBKIT_SNAPSHOT_OPTIONS_NONE, NULL, pictured, d); }
  return G_SOURCE_CONTINUE;
}
static void mirror(Page *p, int w, int h) {
  if (!p->off) return;
  gtk_window_resize(GTK_WINDOW(p->off), w, h);
  if (!p->mirror) { p->lastSize = 0; p->mirror = g_timeout_add(150, frame, GINT_TO_POINTER(p->n)); }
}
static void pointer(Page *p, const char *kind, double x, double y) {
  GtkWidget *v = GTK_WIDGET(p->view); GdkWindow *w = gtk_widget_get_window(v); if (!w) return;
  gboolean down = !strcmp(kind, "down"), up = !strcmp(kind, "up"), drag = !strcmp(kind, "drag");
  GdkEvent *e = gdk_event_new(down ? GDK_BUTTON_PRESS : up ? GDK_BUTTON_RELEASE : GDK_MOTION_NOTIFY);
  GdkSeat *s = gdk_display_get_default_seat(gdk_display_get_default()); GdkDevice *by = s ? gdk_seat_get_pointer(s) : NULL;
  guint32 now = (guint32)(g_get_monotonic_time() / 1000);
  if (down || up) { e->button.window = g_object_ref(w); e->button.time = now; e->button.x = e->button.x_root = x; e->button.y = e->button.y_root = y; e->button.button = 1; e->button.state = up ? GDK_BUTTON1_MASK : 0; }
  else { e->motion.window = g_object_ref(w); e->motion.time = now; e->motion.x = e->motion.x_root = x; e->motion.y = e->motion.y_root = y; e->motion.state = drag ? GDK_BUTTON1_MASK : 0; }
  if (by) { gdk_event_set_device(e, by); gdk_event_set_source_device(e, by); }
  if (down) gtk_widget_grab_focus(v);
  gtk_widget_event(v, e); gdk_event_free(e);
}

// ---- Where it goes. ----
static void stopped(Page *p, const char *kind, const char *u) { char *h = hostOf(u); 
  GString *o = g_string_new(NULL); g_string_append_printf(o, "{\"p\":%d,\"stop\":", p->n); put(o, kind);
  g_string_append(o, ",\"host\":"); put(o, h); g_string_append(o, ",\"url\":"); put(o, u); g_string_append_c(o, '}'); sayLine(o); g_free(h);
}
/** The page wants [a] in a window of its own: a new tab, stopped, or shown here where the person pressed. */
static void another(Page *p, WebKitNavigationAction *a) {
  const char *u = webkit_uri_request_get_uri(webkit_navigation_action_get_request(a)); gboolean mine = webkit_navigation_action_is_user_gesture(a);
  if (p->site && mine && web(u) && ((webkit_navigation_action_get_modifiers(a) & GDK_CONTROL_MASK) || webkit_navigation_action_get_mouse_button(a) == 2)) { sayPage(p->n, "tab", u, NULL, NULL); return; }
  if (p->site && !p->popups) { stopped(p, "popup", u); return; }
  if (p->window && mine && web(u)) { p->asked = TRUE; webkit_web_view_load_uri(p->view, u); }
}
static GtkWidget *created(WebKitWebView *v, WebKitNavigationAction *a, gpointer d) { Page *p = there(GPOINTER_TO_INT(d)); if (p) another(p, a); return NULL; }
static gboolean decide(WebKitWebView *v, WebKitPolicyDecision *c, WebKitPolicyDecisionType t, gpointer d) {
  Page *p = there(GPOINTER_TO_INT(d)); if (!p || t == WEBKIT_POLICY_DECISION_TYPE_RESPONSE) return FALSE;
  WebKitNavigationAction *a = webkit_navigation_policy_decision_get_navigation_action(WEBKIT_NAVIGATION_POLICY_DECISION(c));
  const char *u = webkit_uri_request_get_uri(webkit_navigation_action_get_request(a));
  if (t == WEBKIT_POLICY_DECISION_TYPE_NEW_WINDOW_ACTION) { another(p, a); webkit_policy_decision_ignore(c); return TRUE; }
  WebKitNavigationType k = webkit_navigation_action_get_navigation_type(a);
  if (p->site && k == WEBKIT_NAVIGATION_TYPE_LINK_CLICKED && web(u) && ((webkit_navigation_action_get_modifiers(a) & GDK_CONTROL_MASK) || webkit_navigation_action_get_mouse_button(a) == 2)) { sayPage(p->n, "tab", u, NULL, NULL); webkit_policy_decision_ignore(c); return TRUE; }
  if (p->stopAt) { gsize l = strlen(p->stopAt); if (l && !strncmp(u, p->stopAt, l) && (!u[l] || strchr("/?#", u[l]))) { sayPage(p->n, "go", u, NULL, NULL); webkit_policy_decision_ignore(c); return TRUE; } }
  if (!web(u) && !g_str_has_prefix(u, "about:") && !g_str_has_prefix(u, "blob:") && !g_str_has_prefix(u, "data:")) { webkit_policy_decision_ignore(c); return TRUE; }
  // A page's frames come here too, and WebKitGTK doesn't say which is whose: whether this may leave the site is kept with its
  // address, and looked at as the page itself begins to load (loading). Sent on by a server from there, it is as it was.
  if (p->site) {
    gboolean may = webkit_navigation_action_is_user_gesture(a) || k == WEBKIT_NAVIGATION_TYPE_LINK_CLICKED || k == WEBKIT_NAVIGATION_TYPE_BACK_FORWARD || k == WEBKIT_NAVIGATION_TYPE_RELOAD;
    if (may) { g_free(p->mayGoTo); p->mayGoTo = g_strdup(u); }
  }
  g_free(p->last); p->last = g_strdup(u);
  sayPage(p->n, "go", u, NULL, NULL);
  webkit_policy_decision_use(c); return TRUE;
}
/** The page itself (never a frame of it) begins to load, or is there. To another site: an ad's never; else only where the person
 *  pressed or the app asked. */
static void loading(WebKitWebView *v, WebKitLoadEvent e, gpointer d) {
  Page *p = there(GPOINTER_TO_INT(d)); if (!p) return; const char *u = e == WEBKIT_LOAD_COMMITTED ? webkit_web_view_get_uri(v) : p->last; if (!u) return;
  char *h = hostOf(u);
  if (e == WEBKIT_LOAD_STARTED) { p->mayGo = p->asked || !g_strcmp0(p->mayGoTo, u); p->asked = FALSE; g_clear_pointer(&p->mayGoTo, g_free); }
  if (e == WEBKIT_LOAD_COMMITTED) { g_free(p->at); p->at = g_strdup(h); }
  else if (p->site && e != WEBKIT_LOAD_FINISHED && *h && p->at && *p->at && strcmp(siteOf(h), siteOf(p->at))) {
    if (isAd(p, h) || (!p->popups && !p->mayGo && strictSites && listed(strictSites, p->at))) { char *to = g_strdup(u); webkit_web_view_stop_loading(v); stopped(p, "jump", to); g_free(to); }
  }
  g_free(h);
}
static void told(WebKitUserContentManager *c, WebKitJavascriptResult *r, gpointer d) {
  Page *p = there(GPOINTER_TO_INT(d)); JSCValue *v = webkit_javascript_result_get_js_value(r); if (!p || !jsc_value_is_array(v)) return;
  JSCValue *u = jsc_value_object_get_property_at_index(v, 0), *m = jsc_value_object_get_property_at_index(v, 1);
  if (jsc_value_is_string(u)) { char *a = jsc_value_to_string(u), *b = jsc_value_is_string(m) ? jsc_value_to_string(m) : g_strdup("GET"); sayPage(p->n, "ask", a, "m", b); g_free(a); g_free(b); }
  g_object_unref(u); g_object_unref(m);
}
static gboolean refuse(WebKitWebView *v, WebKitPermissionRequest *r, gpointer d) { webkit_permission_request_deny(r); return TRUE; }
static gboolean quiet(WebKitWebView *v, WebKitScriptDialog *s, gpointer d) { return TRUE; }
static void ended(WebKitWebView *v, WebKitWebProcessTerminationReason r, gpointer d) { Page *p = there(GPOINTER_TO_INT(d)); if (p && !p->closing) sayFlag(p->n, "shut"); }

// ---- Its data: the person's kept in the app's folder, a private space's in memory only. ----
static WebKitWebContext *contextOf(gboolean privately) {
  WebKitWebContext **c = privately ? &apart : &common; if (*c) return *c;
  WebKitWebsiteDataManager *m;
  if (privately) m = webkit_website_data_manager_new_ephemeral();
  else {
    char *data = g_build_filename(dataDir, "data", NULL), *cache = g_build_filename(dataDir, "cache", NULL);
    m = webkit_website_data_manager_new("base-data-directory", data, "base-cache-directory", cache, NULL); g_free(data); g_free(cache);
  }
  webkit_website_data_manager_set_persistent_credential_storage_enabled(m, FALSE);
  // The proxy set in StreamLah (host:port): every page goes through it but this computer's own and its network's.
  const char *to = g_getenv("STREAMLAH_PROXY");
  if (to && *to) {
    const char *near[] = {"localhost", "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "::1", "*.local", "*.lan", NULL};
    char *u = g_strdup_printf("http://%s", to); WebKitNetworkProxySettings *s = webkit_network_proxy_settings_new(u, near);
    webkit_website_data_manager_set_network_proxy_settings(m, WEBKIT_NETWORK_PROXY_MODE_CUSTOM, s); webkit_network_proxy_settings_free(s); g_free(u);
  }
  *c = webkit_web_context_new_with_website_data_manager(m);
  if (sandboxed) webkit_web_context_set_sandbox_enabled(*c, TRUE);
  if (!privately) { char *f = g_build_filename(dataDir, "cookies.sqlite", NULL); webkit_cookie_manager_set_persistent_storage(webkit_website_data_manager_get_cookie_manager(m), f, WEBKIT_COOKIE_PERSISTENT_STORAGE_SQLITE); g_free(f); }
  g_object_unref(m); return *c;
}
static WebKitCookieManager *jar(WebKitWebContext *c) { return webkit_website_data_manager_get_cookie_manager(webkit_web_context_get_website_data_manager(c)); }

static void openPage(int n, JSCValue *o) {
  Page *p = g_new0(Page, 1); p->n = n; gpointer d = GINT_TO_POINTER(n);
  p->site = flag(o, "site", FALSE); p->popups = flag(o, "popups", TRUE); p->shielded = flag(o, "shield", TRUE); gboolean plays = flag(o, "plays", FALSE);
  char *f = str(o, "filters"); JSCValue *any = f ? has(o, "fany") : NULL;
  if (any) {
    g_free(filterId); filterId = g_strdup(f); g_clear_pointer(&filterAny, g_hash_table_unref); g_clear_pointer(&filterThird, g_hash_table_unref);
    filterAny = set(o, "fany"); filterThird = set(o, "fthird"); g_clear_pointer(&filterPages, g_hash_table_unref); filterPages = set(o, "fpages");
    // In pieces of 25,000, as WebKit takes no more than it can hold in one.
    char *code = g_strdup_printf("(function(o){var m=%s,r=[];[[o.fany,false],[o.fthird||[],true]].forEach(function(x){for(var i=0;i<x[0].length;i+=25000)r.push(m(x[0].slice(i,i+25000),x[1]))});return r})", MAKE);
    JSCValue *make = jsc_context_evaluate(js, code, -1); g_clear_object(&filterRulesOf); filterRulesOf = jsc_value_function_call(make, JSC_TYPE_VALUE, o, G_TYPE_NONE);
    g_object_unref(make); g_free(code); g_object_unref(any);
    char *mine = g_strdup_printf("filters-%s-", filterId); for (char *c = mine; *c; c++) if (!g_ascii_isalnum(*c) && *c != '-') *c = '-';
    webkit_user_content_filter_store_fetch_identifiers(store, NULL, dropOld, mine);
  }
  p->filtered = f && !g_strcmp0(f, filterId); g_free(f);
  p->blocked = set(o, "block");
  JSCValue *b = has(o, "block");
  if (b) { JSCValue *make = jsc_context_evaluate(js, MAKE, -1), *r = jsc_value_function_call(make, JSC_TYPE_VALUE, b, G_TYPE_BOOLEAN, FALSE, G_TYPE_NONE); if (g_hash_table_size(p->blocked)) p->blockList = jsc_value_to_string(r); g_object_unref(r); g_object_unref(make); g_object_unref(b); }
  p->content = webkit_user_content_manager_new();
  char *watch = str(o, "watch");
  if (watch && *watch) { WebKitUserScript *s = webkit_user_script_new(watch, WEBKIT_USER_CONTENT_INJECT_ALL_FRAMES, WEBKIT_USER_SCRIPT_INJECT_AT_DOCUMENT_START, NULL, NULL); webkit_user_content_manager_add_script(p->content, s); webkit_user_script_unref(s); }
  g_free(watch);
  g_signal_connect(p->content, "script-message-received::sl", G_CALLBACK(told), d); webkit_user_content_manager_register_script_message_handler(p->content, "sl");
  // A page a video is looked for on plays it by itself, as a person's press would start it.
  WebKitWebsitePolicies *w = webkit_website_policies_new_with_policies("autoplay", plays ? WEBKIT_AUTOPLAY_ALLOW : p->site ? WEBKIT_AUTOPLAY_ALLOW_WITHOUT_SOUND : WEBKIT_AUTOPLAY_DENY, NULL);
  p->view = g_object_ref_sink(g_object_new(WEBKIT_TYPE_WEB_VIEW, "web-context", contextOf(flag(o, "private", FALSE)), "user-content-manager", p->content, "website-policies", w, NULL)); g_object_unref(w);
  WebKitSettings *s = webkit_web_view_get_settings(p->view);
  webkit_settings_set_enable_developer_extras(s, inspectable); webkit_settings_set_enable_back_forward_navigation_gestures(s, TRUE); 
  // Each asks here (created), which stops and tells it.
  webkit_settings_set_javascript_can_open_windows_automatically(s, TRUE);
  webkit_web_view_set_is_muted(p->view, !p->site);
  g_signal_connect(p->view, "decide-policy", G_CALLBACK(decide), d); g_signal_connect(p->view, "create", G_CALLBACK(created), d);
  g_signal_connect(p->view, "load-changed", G_CALLBACK(loading), d); g_signal_connect(p->view, "permission-request", G_CALLBACK(refuse), d);
  g_signal_connect(p->view, "script-dialog", G_CALLBACK(quiet), d); g_signal_connect(p->view, "web-process-terminated", G_CALLBACK(ended), d);
  g_signal_connect(p->view, "button-press-event", G_CALLBACK(pressedMouse), d);
  g_hash_table_insert(pages, d, p); shield(p);
  // Drawn, so that it runs as a page in view does, but nowhere to be seen.
  p->off = gtk_window_new(GTK_WINDOW_POPUP); gtk_window_set_accept_focus(GTK_WINDOW(p->off), FALSE); gtk_window_set_default_size(GTK_WINDOW(p->off), 1000, 760);
  gtk_container_add(GTK_CONTAINER(p->off), GTK_WIDGET(p->view)); gtk_window_move(GTK_WINDOW(p->off), -20000, -20000); gtk_widget_show_all(p->off);
}
static void closePage(Page *p) {
  p->closing = TRUE; stopMirror(p); g_hash_table_steal(pages, GINT_TO_POINTER(p->n));
  webkit_web_view_stop_loading(p->view); webkit_user_content_manager_unregister_script_message_handler(p->content, "sl");
  if (p->window) gtk_widget_destroy(p->window);
  if (p->off) gtk_widget_destroy(p->off);
  g_object_unref(p->view); g_object_unref(p->content);
  if (p->blocked) g_hash_table_unref(p->blocked);
  g_free(p->blockList); g_free(p->stopAt); g_free(p->at); g_free(p->mayGoTo); g_free(p->last); g_free(p);
}

// ---- What the app asks. ----
static void ran(GObject *v, GAsyncResult *r, gpointer d) {
  JSCValue *x = webkit_web_view_evaluate_javascript_finish(WEBKIT_WEB_VIEW(v), r, NULL); char *j = x ? jsc_value_to_json(x, 0) : NULL;
  GString *o = g_string_new(NULL); put(o, j ? j : "null"); answer(GPOINTER_TO_INT(d), o->str); g_string_free(o, TRUE); g_free(j); if (x) g_object_unref(x);
}
static void run(Page *p, const char *code) { webkit_web_view_evaluate_javascript(p->view, code, -1, NULL, NULL, NULL, NULL, NULL); }
static void gotCookies(GObject *m, GAsyncResult *r, gpointer d) {
  GList *l = webkit_cookie_manager_get_cookies_finish(WEBKIT_COOKIE_MANAGER(m), r, NULL); GString *o = g_string_new("{"); GHashTable *seen = g_hash_table_new(g_str_hash, g_str_equal);
  for (GList *i = l; i; i = i->next) { const char *k = soup_cookie_get_name(i->data); if (!g_hash_table_add(seen, (gpointer)k)) continue; if (o->len > 1) g_string_append_c(o, ','); put(o, k); g_string_append_c(o, ':'); put(o, soup_cookie_get_value(i->data)); }
  g_string_append_c(o, '}'); answer(GPOINTER_TO_INT(d), o->str); g_string_free(o, TRUE); g_hash_table_unref(seen); g_list_free_full(l, (GDestroyNotify)soup_cookie_free);
}
typedef struct { int n; char *site; int left; GList *(*finish)(WebKitCookieManager *, GAsyncResult *, GError **); } Forget;
static void forgot(Forget *f) { if (--f->left > 0) return; answer(f->n, "true"); g_free(f->site); g_free(f); }
static void dropped(GObject *m, GAsyncResult *r, gpointer d) { webkit_cookie_manager_delete_cookie_finish(WEBKIT_COOKIE_MANAGER(m), r, NULL); forgot(d); }
static void toForget(GObject *m, GAsyncResult *r, gpointer d) {
  Forget *f = d; GList *l = f->finish(WEBKIT_COOKIE_MANAGER(m), r, NULL); f->left = 1;
  for (GList *i = l; i; i = i->next) {
    const char *h = soup_cookie_get_domain(i->data); if (h && *h == '.') h++; if (!h) continue; gsize a = strlen(h), b = strlen(f->site);
    if (!g_ascii_strcasecmp(h, f->site) || (a > b && h[a - b - 1] == '.' && !g_ascii_strcasecmp(h + a - b, f->site))) { f->left++; webkit_cookie_manager_delete_cookie(WEBKIT_COOKIE_MANAGER(m), i->data, NULL, dropped, f); }
  }
  g_list_free_full(l, (GDestroyNotify)soup_cookie_free); forgot(f);
}
static void forget(int n, char *site) {
  Forget *f = g_new0(Forget, 1); f->n = n; f->site = site ? site : g_strdup(""); WebKitCookieManager *m = jar(contextOf(FALSE));
  // Every cookie can be asked for from WebKitGTK 2.42; before it, those the site's own address is sent.
  void (*all)(WebKitCookieManager *, GCancellable *, GAsyncReadyCallback, gpointer) = dlsym(RTLD_DEFAULT, "webkit_cookie_manager_get_all_cookies");
  f->finish = dlsym(RTLD_DEFAULT, "webkit_cookie_manager_get_all_cookies_finish");
  if (all && f->finish) { all(m, NULL, toForget, f); return; }
  f->finish = webkit_cookie_manager_get_cookies_finish; char *u = g_strdup_printf("https://%s/", f->site); webkit_cookie_manager_get_cookies(m, u, NULL, toForget, f); g_free(u);
}
static void eachHeader(JSCValue *h, SoupMessageHeaders *to) { char **k = jsc_value_object_enumerate_properties(h); for (char **i = k; i && *i; i++) { char *v = str(h, *i); if (v) soup_message_headers_replace(to, *i, v); g_free(v); } g_strfreev(k); }
static void heard(JSCValue *o) {
  char *op = str(o, "op"); int n = (int)num(o, "n", 0), at = (int)num(o, "p", 0); if (!op) return;
#define IS(x) !strcmp(op, x)
  Page *p = there(at);
  if (IS("open")) { if (!p) openPage(at, o); }
  else if (IS("forget")) forget(n, str(o, "site"));
  else if (IS("unprivate")) g_clear_object(&apart);
  else if (IS("inspectable")) { inspectable = flag(o, "on", FALSE); GHashTableIter i; gpointer v; g_hash_table_iter_init(&i, pages); while (g_hash_table_iter_next(&i, NULL, &v)) webkit_settings_set_enable_developer_extras(webkit_web_view_get_settings(((Page *)v)->view), inspectable); }
  else if (!p) { if (n) answer(n, "null"); }
  else if (IS("load")) {
    char *u = str(o, "url"); JSCValue *h = has(o, "headers"); WebKitURIRequest *r = webkit_uri_request_new(u ? u : "about:blank"); SoupMessageHeaders *to = webkit_uri_request_get_http_headers(r);
    if (h && to) eachHeader(h, to);
    p->asked = TRUE; webkit_web_view_load_request(p->view, r); g_object_unref(r); if (h) g_object_unref(h); g_free(u);
  }
  else if (IS("eval") || IS("pip")) { char *c = str(o, "js"); webkit_web_view_evaluate_javascript(p->view, c ? c : "", -1, NULL, NULL, NULL, ran, GINT_TO_POINTER(n)); g_free(c); }
  else if (IS("inspect")) openInspector(p);
  else if (IS("cookies")) { char *u = str(o, "url"); webkit_cookie_manager_get_cookies(jar(webkit_web_view_get_context(p->view)), u ? u : "", NULL, gotCookies, GINT_TO_POINTER(n)); g_free(u); }
  else if (IS("agent")) { char *a = str(o, "name"); webkit_settings_set_user_agent(webkit_web_view_get_settings(p->view), a); g_free(a); }
  else if (IS("stop")) { g_free(p->stopAt); p->stopAt = str(o, "at"); }
  else if (IS("strict")) { g_clear_pointer(&strictSites, g_hash_table_unref); strictSites = set(o, "sites"); }
  else if (IS("popups")) p->popups = flag(o, "on", TRUE);
  else if (IS("shield")) { gboolean on = flag(o, "on", TRUE); if (on != p->shielded) { p->shielded = on; shield(p); } }
  else if (IS("show")) { char *t = str(o, "title"); show(p, t); g_free(t); }
  else if (IS("hidden")) { if (p->window) { if (flag(o, "on", FALSE)) gtk_widget_hide(p->window); else gtk_widget_show(p->window); } }
  else if (IS("mirror")) mirror(p, MAX(1, (int)num(o, "w", 980)), MAX(1, (int)num(o, "h", 720)));
  else if (IS("pointer")) { char *k = str(o, "kind"); pointer(p, k ? k : "move", num(o, "x", 0), num(o, "y", 0)); g_free(k); }
  else if (IS("scroll")) {
    // The nearest part under the pointer that scrolls, else the page.
    char x[G_ASCII_DTOSTR_BUF_SIZE], y[G_ASCII_DTOSTR_BUF_SIZE], dx[G_ASCII_DTOSTR_BUF_SIZE], dy[G_ASCII_DTOSTR_BUF_SIZE];
    g_ascii_dtostr(x, sizeof x, num(o, "x", 0)); g_ascii_dtostr(y, sizeof y, num(o, "y", 0)); g_ascii_dtostr(dx, sizeof dx, num(o, "dx", 0)); g_ascii_dtostr(dy, sizeof dy, num(o, "dy", 0));
    char *c = g_strdup_printf("(function(){var e=document.elementFromPoint(%s,%s);while(e&&e!==document.body&&e!==document.documentElement&&!(e.scrollHeight>e.clientHeight&&/(auto|scroll)/.test(getComputedStyle(e).overflowY)))e=e.parentElement;(e&&e!==document.body&&e!==document.documentElement?e:window).scrollBy(%s,%s)})()", x, y, dx, dy);
    run(p, c); g_free(c);
  }
  else if (IS("close")) closePage(p);
  g_free(op);
}
static void line(GObject *s, GAsyncResult *r, gpointer d) {
  gsize n; char *l = g_data_input_stream_read_line_finish(G_DATA_INPUT_STREAM(s), r, &n, NULL);
  // The app is gone: so is this.
  if (!l) { gtk_main_quit(); return; }
  JSCValue *o = jsc_value_new_from_json(js, l); if (o && jsc_value_is_object(o)) heard(o); if (o) g_object_unref(o); jsc_context_clear_exception(js); g_free(l);
  g_data_input_stream_read_line_async(G_DATA_INPUT_STREAM(s), G_PRIORITY_DEFAULT, NULL, line, NULL);
}
/** Pages can be kept in a sandbox of their own, as Epiphany's: by Flatpak inside one, else where bubblewrap works (some systems
 *  don't let it, and WebKit's pages then wouldn't start at all). */
static gboolean canSandbox(void) {
  if (g_file_test("/.flatpak-info", G_FILE_TEST_EXISTS)) return TRUE;
  if (!g_file_test("/usr/bin/bwrap", G_FILE_TEST_IS_EXECUTABLE) || !g_file_test("/usr/bin/xdg-dbus-proxy", G_FILE_TEST_IS_EXECUTABLE)) return FALSE;
  char *a[] = {"/usr/bin/bwrap", "--ro-bind", "/", "/", "--proc", "/proc", "--dev", "/dev", "--unshare-all", "/bin/true", NULL}; int code = -1;
  return g_spawn_sync(NULL, a, NULL, G_SPAWN_STDOUT_TO_DEV_NULL | G_SPAWN_STDERR_TO_DEV_NULL, NULL, NULL, NULL, NULL, &code, NULL) && code == 0;
}
int main(int argc, char **argv) {
  // Whether this system has what it takes (the app asks before it offers websites): it started, so it does.
  if (argc > 1 && !strcmp(argv[1], "--there")) return 0;
  // NVIDIA's own driver draws WebKitGTK's pages blank by way of DMA-BUF.
  if (g_file_test("/proc/driver/nvidia/version", G_FILE_TEST_EXISTS)) g_setenv("WEBKIT_DISABLE_DMABUF_RENDERER", "1", FALSE);
  g_set_prgname("streamlah"); gdk_set_program_class("Streamlah");
  // X11, as the app's own window is (XWayland's under Wayland, which lets no window be off the screen).
  gdk_set_allowed_backends("x11");
  if (!gtk_init_check(&argc, &argv)) return 1;
  dataDir = g_strdup(argc > 1 ? argv[1] : g_get_user_cache_dir()); g_mkdir_with_parents(dataDir, 0700);
  sandboxed = canSandbox(); pages = g_hash_table_new(NULL, NULL);
  // WebKit first: JavaScriptCore begun by itself before it leaves WebKit's own processes unheard.
  contextOf(FALSE); js = jsc_context_new();
  char *f = g_build_filename(dataDir, "rules", NULL); store = webkit_user_content_filter_store_new(f); g_free(f);
  rules = g_hash_table_new_full(g_str_hash, g_str_equal, g_free, (GDestroyNotify)webkit_user_content_filter_unref); waitingFor = g_hash_table_new_full(g_str_hash, g_str_equal, g_free, (GDestroyNotify)g_array_unref);
  GInputStream *in = g_unix_input_stream_new(0, FALSE); GDataInputStream *lines = g_data_input_stream_new(in);
  g_data_input_stream_read_line_async(lines, G_PRIORITY_DEFAULT, NULL, line, NULL);
  gtk_main(); return 0;
}
