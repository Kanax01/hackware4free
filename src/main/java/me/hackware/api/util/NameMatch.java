package me.hackware.api.util;

/** Non-overlapping player name match in a line's plain text. */
public record NameMatch(int start, int end, String name, boolean online) {}
