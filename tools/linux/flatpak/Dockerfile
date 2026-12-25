# What tools/linux-flatpak.sh makes StreamLah's Flatpak with, and tries it in: Flatpak itself, the GNOME runtime
# the app runs on (from Flathub; Freedesktop's with WebKitGTK, which websites open with) and a screen of its own (Xvfb) for the app's own check.
FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends flatpak ca-certificates xvfb xauth dbus-x11 \
    && rm -rf /var/lib/apt/lists/*
ARG RUNTIME=50
RUN flatpak remote-add --if-not-exists flathub https://dl.flathub.org/repo/flathub.flatpakrepo \
    && flatpak install -y --noninteractive flathub "org.gnome.Platform//$RUNTIME"
