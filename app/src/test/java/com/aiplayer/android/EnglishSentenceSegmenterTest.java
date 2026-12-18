package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

public class EnglishSentenceSegmenterTest {
    private static List<String> split(String text) {
        return TelegramSpeechText.sentences(text, Locale.US, 4000);
    }

    @Test public void dictionaryAndSeparatedParticles() {
        assertTrue(EnglishPhrasalVerbs.COUNT >= 500);
        for (String s : List.of("give up","figured out","looking forward to","picked it up",
                "turn the television off","turned the lights on","came up with","ran out of","broke the ice")) {
            String[] words = s.split(" ");
            assertEquals(s,words.length-1,EnglishPhrasalVerbs.last(words,0));
            assertEquals(List.of(s), EnglishSentenceSegmenter.text(s,4,null,true,null).stream()
                    .map(i -> s.substring(0,i)).collect(java.util.stream.Collectors.toList()));
        }
    }

    @Test public void examplesAndQuestions() {
        assertEquals(List.of("I went to the supermarket yesterday.", "I bought some food and then I went home."),
                EnglishTranslationInput.sentences("i went to the supermarket yesterday i bought some food and then i went home",null));
        assertEquals(List.of("Do you have any plans tonight?", "No, not really.", "Why?",
                        "Do you want to go out for dinner?", "Sure, that sounds great.", "What time?"),
                EnglishTranslationInput.sentences("do you have any plans tonight no not really why do you want to go out for dinner sure that sounds great what time",null));
        assertEquals("You're coming with us, aren't you?",EnglishPunctuationRestorer.restore("you're coming with us aren't you"));
        assertEquals("Well, I think, um, we should leave now.",EnglishPunctuationRestorer.restore("well i think um we should leave now"));
        assertEquals("I use YouTube on Monday.",EnglishPunctuationRestorer.restore("i use youtube on monday"));
        assertEquals("https://example.org/i",EnglishPunctuationRestorer.restore("https://example.org/i"));
        assertEquals(List.of("I arrived at 3 p.m.","She was late."),split("I arrived at 3 p.m. She was late."));
        assertEquals(List.of("We met Dr. Lee in the U.S. last week.","Then we left."),split("We met Dr. Lee in the U.S. last week. Then we left."));
    }

    @Test public void dependentAndReportedSpeech() {
        for (String text : List.of("i don't think you should go there alone","i don't know where he went",
                "i'll call you when i arrive","do you have any idea what time it is",
                "i left the book where you told me","the person who called me is my brother",
                "i wonder why he left","she told me how she did it","i am not sure if you can come",
                "he asked me whether i could come","the man who called you yesterday is my brother",
                "although i was very tired i decided to finish my work before going home",
                "if it rains tomorrow we will stay inside","i think that she will come",
                "you should never give up on your dreams","i really want to go to the beach tomorrow",
                "he didn't tell you did he","not only did he win but he also broke the record")) {
            assertEquals(text,List.of(text),split(text));
        }
    }

    @Test public void mixedDialogueCorpus() {
        String[] prompts={"do you like coffee","are you coming tonight","can you help me","where did he go",
                "what time is it","have you ever been there","when will they arrive","did you hear that",
                "should we try again","could you give me a hand","is it too late","why did you call me",
                "would you mind waiting","how long will it take","are they still here","do you remember me",
                "can we start now","does it work","will you be there","did you finish your homework",
                "is this the right place","what do you think","who called last night","how much does it cost","may i come in"};
        String[] responses={"yes i think so","no i can't","sure that sounds good","absolutely","not really",
                "nope","yeah i do","exactly","that's right","of course","sorry i forgot","i'm fine",
                "hold on","just a second","wait a minute","thank you","no way","seriously","oh yeah","thanks for asking"};
        String[] statements={"i stayed at home yesterday","she called me last night","they arrived on time","we bought a new car",
                "i went to school today","we finished our work early","the bus arrived late","he drove home alone","it started to rain",
                "i lost my keys","we talked about the trip","they decided to leave","the meeting ended early","my phone stopped working",
                "the show was great","we finally got home","i opened the window","he missed his flight","i did not sleep well",
                "they moved to london","i liked the movie","she took the day off","we ran out of time","the train had already left","i saw a bird"};
        int correct=0,predicted=0,labels=0;
        for (String[] group : List.of(prompts,statements)) for(String first:group) for(int i=0;i<responses.length;i++) {
            String second=group==prompts ? responses[i] : prompts[i];
            String text=first+" "+second;
            List<String> parts=split(text);
            assertEquals(text,String.join(" ",parts));
            int offset=0;
            for(String part:parts) {
                offset+=part.length();
                if(offset==first.length()) correct++;
                offset++;
            }
            predicted+=parts.size()-1;
            labels++;
        }
        double f1=2.0*correct/(predicted+labels);
        System.out.println("English synthetic: labels="+labels+" correct="+correct+" predicted="+predicted+" F1="+f1);
        assertEquals(1000,labels);
        assertTrue(f1>=.92);
    }

    @Test public void abbreviationsAndNumbers() {
        for(String entity:List.of("Dr. Lee","Mr. Smith","J. K. Rowling","the U.S. embassy","10:30 a.m. today",
                "Dec. 18, 2026","v0.2.3","12.5%","$1,250.50","1.25 kg","120 km/h","https://example.org/i?q=2.0",
                "me@example.net","Prof. Jones","the U.K. office","Mrs. White","e.g. apples","i.e. today","Acme Inc. shares","iPhone 17 Pro Max")) {
            for(int i=1;i<=10;i++) {
                String s="Item "+i+" refers to "+entity+" in the notes.";
                assertEquals(s,List.of(s,"Next item."),split(s+" Next item."));
            }
        }
    }

    @Test public void questionsAndNegatives() {
        for(String aux:List.of("do","did","can","could","will","would","should","must","have","might")) {
            for(String verb:List.of("go","leave","start","wait","call","stop","work","pay","stay","help")) {
                String q=aux+" you "+verb+" now";
                assertTrue(q,EnglishPunctuationRestorer.restore(q).endsWith("?"));
                String negative="i "+aux+" not "+verb+" today";
                assertEquals(List.of(negative),split(negative));
                assertTrue(EnglishPunctuationRestorer.restore(negative).endsWith("."));
            }
        }
    }

    @Test public void timestampsAndLimits() {
        for(boolean live:new boolean[]{true,false}) {
            List<TranscriptCue> cues=new ArrayList<>();
            SpokenSentences stream=new SpokenSentences(cues,"en-US",live,null);
            int t=100;
            String raw="please turn the television off before you go";
            for(String word:raw.split(" ")) {
                if (word.equals("off")) t+=1300;
                stream.add(word,t,t+120);
                t+=150;
            }
            stream.finish();
            assertEquals(1,cues.size());
            assertEquals(raw,cues.get(0).sourceText);
            assertEquals(2000,cues.get(0).wordStarts.optJSONArray(4).optLong(1));
            String longText=String.join(" ",java.util.Collections.nCopies(90,"go"));
            List<String> parts=split(longText);
            assertEquals(longText,String.join(" ",parts));
            assertTrue(parts.stream().allMatch(s->s.split(" ").length<=35));
        }
        EnglishSpeechRate rate=new EnglishSpeechRate();
        int threshold=0;
        for(int i=0;i<15;i++) threshold=rate.add(i*200);
        assertEquals(300,threshold);
        assertEquals(550,rate.add(40000));
    }
}
