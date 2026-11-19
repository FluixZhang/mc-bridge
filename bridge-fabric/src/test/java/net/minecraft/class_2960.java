package net.minecraft;

/** Identifier stand-in required by the real Event.DEFAULT_PHASE and phase ordering. */
public record class_2960(String namespace, String path) implements Comparable<class_2960> {
    @Override public int compareTo(class_2960 other) { return toString().compareTo(other.toString()); }
    @Override public String toString() { return namespace + ":" + path; }
}
