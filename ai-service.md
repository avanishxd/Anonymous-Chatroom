# AI Moderation & Behavior Analysis Service

## 1. Objective

The AI service is NOT a sentiment tool, but a comprehensive behavior analysis engine. Its primary purpose is to:
- Detect toxicity in real-time.
- Understand intent (e.g., friendly, aggressive, sarcastic, neutral) behind user messages.
- Support proactive abuse prevention.
- Provide actionable behavioral signals to the backend reputation system.

## 2. Problem Formulation

We formulate this as a multi-task NLP problem rather than a single-label classification.

**Input:**
- The current message.
- A short conversation context window (the last 2–3 messages).

**Output:**
- A continuous toxicity score ranging from 0 to 1.
- Intent classification.
- Sentiment (used as a supplementary supporting signal).
- Specific flags (e.g., abuse, insult, threat, none).

This combined inference approach yields a deeper understanding of the conversation dynamics.

## 3. Model Architecture

The system utilizes a hybrid model architecture, deploying multiple specialized models:

**Primary Models:**
- `cardiffnlp/twitter-roberta-base-sentiment-latest`: Handles sentiment and contextual understanding.
- `unitary/toxic-bert`: Dedicated to toxicity detection.

In this architecture, one model processes sentiment and context while the other handles toxicity. Their outputs are then combined to form a complete picture of the user's behavior. An optional LLM fallback may be introduced for highly ambiguous cases that require deeper reasoning.

## 4. Context Handling

Analyzing messages in isolation often leads to misinterpretation. The AI service relies on conversation history to understand context.

**Input Format:**
```json
{
  "current_message": "string",
  "previous_messages": ["string", "string"]
}
```

By concatenating the current message with previous messages, the models can accurately contextualize slang and sarcasm. For example, a phrase like "bro you are crazy" might be flagged as hostile in isolation, but when interpreted using the surrounding context, it can be correctly identified as friendly banter.

## 5. Slang & Informal Language Handling

Given the informal nature of chat data, standard NLP models can struggle with abbreviations, slang, and typos. To address this, a rule-based normalization layer is applied prior to inference.

This layer handles context-dependent transformations. For instance, "wtf" might be interpreted as surprise or hostility depending on the context, and words like "crazy" are normalized without being automatically flagged as negative.

## 6. Inference Pipeline

The processing pipeline is executed step-by-step for each message:

1. Receive the incoming analysis request.
2. Preprocess the text (apply the rule-based normalization layer).
3. Merge the current message with its historical context.
4. Run the sentiment/intent model.
5. Run the toxicity model.
6. Combine the model outputs.
7. Apply rule-based interpretation to the aggregated results.
8. Return a structured JSON result to the caller.

## 7. Output Format

The service responds with a strict JSON structure containing the combined inference results:

```json
{
  "toxicity_score": 0.15,
  "sentiment": "positive | neutral | negative",
  "intent": "friendly | aggressive | sarcastic | neutral",
  "confidence": 0.92,
  "flags": ["none"]
}
```

## 8. Integration with Backend

The AI service operates as a stateless, standalone component. The integration workflow is designed to prioritize chat performance:

- The backend calls the AI service asynchronously.
- The AI inference result does NOT block message delivery in the chat.
- Once the AI service returns its analysis, the backend uses the result to silently update the user's reputation score.

## 9. Performance Design

To ensure the service can handle real-time chat traffic efficiently:
- Models are loaded into memory only once at startup.
- Inference is optimized using `torch.no_grad()` to reduce memory consumption and speed up processing.
- Lightweight models (like RoBERTa-base and BERT variants) are deliberately chosen for real-time speed.
- The overall target response time per request is `<100 ms`.

## 10. Limitations

While highly effective, the current design has known constraints:
- Sarcasm detection is not perfect and can occasionally misclassify intent.
- The accuracy of slang interpretation is heavily dependent on the quality of the provided context window.
- As with any NLP model, inherent biases may be present.
- Fallback mechanisms (e.g., human moderation or LLM escalation) are required for edge cases.

## 11. Future Enhancements

Planned improvements for the AI Moderation service include:
- Fine-tuning the primary models on our own domain-specific chat dataset.
- Enhancing sarcasm detection capabilities.
- Adding multilingual support to analyze non-English messages.
- Integrating a fully operational LLM fallback layer for highly complex or ambiguous scenarios.

## 12. One-Line Summary (for PPT)

"This system uses a hybrid NLP-based AI microservice to perform real-time contextual behavior analysis, enabling safe and abuse-resistant anonymous communication without storing user identity."
