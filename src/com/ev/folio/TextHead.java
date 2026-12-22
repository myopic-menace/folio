package com.ev.folio;

import java.util.regex.Pattern;

/** Tells the chapter headings of a plain text book from its sentences. Pure Java (test/NT.java). */
final class TextHead {
    private TextHead() {}

    /** Up to 399; the end makes sure there was a numeral at all. */
    static final String ROMAN = "c{0,3}(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})(?<=[ivxlc])";
    static final String NUMBERS = "(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|(twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)([\\s-]+(one|two|three|four|five|six|seven|eight|nine))?|(a|one)\\s+hundred)";
    static final String ORDINALS = "first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|eleventh|twelfth|last|final";
    /** Headings in a plain text book. */
    static final Pattern HEAD = Pattern.compile("^\\s*((chapter|book|part|letter|section)\\s+([0-9]+|" + ROMAN + "|" + NUMBERS + "|the\\s+(" + ORDINALS + ")|[a-z](?=\\s*([.:\\u2013\\u2014-]|$)))\\b.{0,60}|" + ROMAN + "\\.?|prologue|epilogue|preface|introduction)\\s*$", Pattern.CASE_INSENSITIVE);
    /** Up to 3.2.1, which took "Part of me wanted to leave." and "Did" for headings too. A long book is still cut into parts where it was then, because places and highlights count from there. */
    static final Pattern CUT = Pattern.compile("^\\s*((chapter|book|part|letter|section)\\s+([0-9]+|[ivxlcdm]+|[a-z]+)\\b.{0,60}|[ivxlcdm]{1,7}\\.?|prologue|epilogue|preface|introduction)\\s*$", Pattern.CASE_INSENSITIVE);
}
