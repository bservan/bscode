package dev.bscode.jira.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class AdfTest {

    private final ObjectMapper json = new ObjectMapper();

    private String md(String adf) throws Exception {
        return Adf.toMarkdown(json.readTree(adf));
    }

    @Test
    void textWithMarksLinksMentionsAndBreaks() throws Exception {
        assertEquals("Hi **bold** *it* `code` ~~gone~~ [site](https://x.test) @Ann  \nnext line", md("""
                {"type":"doc","version":1,"content":[{"type":"paragraph","content":[
                  {"type":"text","text":"Hi "},
                  {"type":"text","text":"bold","marks":[{"type":"strong"}]},{"type":"text","text":" "},
                  {"type":"text","text":"it","marks":[{"type":"em"}]},{"type":"text","text":" "},
                  {"type":"text","text":"code","marks":[{"type":"code"}]},{"type":"text","text":" "},
                  {"type":"text","text":"gone","marks":[{"type":"strike"}]},{"type":"text","text":" "},
                  {"type":"text","text":"site","marks":[{"type":"link","attrs":{"href":"https://x.test"}}]},
                  {"type":"text","text":" "},{"type":"mention","attrs":{"id":"1","text":"@Ann"}},
                  {"type":"hardBreak"},{"type":"text","text":"next line"}]}]}"""));
    }

    @Test
    void headingsListsCodeQuotesRulesAndTables() throws Exception {
        assertEquals("""
                ## Steps

                1. one
                2. two
                   - nested

                ```java
                int x;
                ```

                > quoted

                ---

                | a | b |
                | --- | --- |
                | 1 | 2 |

                *[attachment]*""", md("""
                {"type":"doc","version":1,"content":[
                  {"type":"heading","attrs":{"level":2},"content":[{"type":"text","text":"Steps"}]},
                  {"type":"orderedList","attrs":{"order":1},"content":[
                    {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"one"}]}]},
                    {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"two"}]},
                      {"type":"bulletList","content":[{"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"nested"}]}]}]}]}]},
                  {"type":"codeBlock","attrs":{"language":"java"},"content":[{"type":"text","text":"int x;"}]},
                  {"type":"blockquote","content":[{"type":"paragraph","content":[{"type":"text","text":"quoted"}]}]},
                  {"type":"rule"},
                  {"type":"table","content":[
                    {"type":"tableRow","content":[{"type":"tableHeader","content":[{"type":"paragraph","content":[{"type":"text","text":"a"}]}]},
                                                  {"type":"tableHeader","content":[{"type":"paragraph","content":[{"type":"text","text":"b"}]}]}]},
                    {"type":"tableRow","content":[{"type":"tableCell","content":[{"type":"paragraph","content":[{"type":"text","text":"1"}]}]},
                                                  {"type":"tableCell","content":[{"type":"paragraph","content":[{"type":"text","text":"2"}]}]}]}]},
                  {"type":"mediaSingle","content":[{"type":"media","attrs":{"id":"x"}}]}]}"""));
    }

    @Test
    void unknownNodesShowTheirTextAndNothingIsEmpty() throws Exception {
        assertEquals("inside", md("""
                {"type":"doc","content":[{"type":"futureThing","content":[{"type":"paragraph","content":[{"type":"text","text":"inside"}]}]}]}"""));
        assertEquals("", Adf.toMarkdown(null));
        assertEquals("", md("{\"type\":\"doc\",\"content\":[]}"));
    }

    @Test
    void plainTextBecomesParagraphsWithBreaks() throws Exception {
        assertEquals("""
                {"type":"doc","version":1,"content":[{"type":"paragraph","content":[{"type":"text","text":"Done."},\
                {"type":"hardBreak"},{"type":"text","text":"See PR."}]},{"type":"paragraph","content":[{"type":"text","text":"Thanks"}]}]}""",
                json.writeValueAsString(Adf.fromText("Done.\nSee PR.\n\n\nThanks\n")));
        assertEquals("Done.  \nSee PR.\n\nThanks", Adf.toMarkdown(Adf.fromText("Done.\nSee PR.\n\nThanks")));
    }
}
