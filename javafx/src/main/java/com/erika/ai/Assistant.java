package com.erika.ai;

/** LangChain4j service interface: one user utterance in, final spoken answer out.
 *  The tool-calling loop (model -> @Tool -> model) runs inside LangChain4j. */
public interface Assistant {
    String chat(String userMessage);
}
