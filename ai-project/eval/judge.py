"""可选 Ragas 忠实度评测，作为硬断言之外的第二层证据。"""
import asyncio
import math

from clients.telemetry import CURRENT_TRACE, RequestTrace, TraceCallbacks


async def faithfulness(model, question, answer, contexts, timeout=60, metric_factory=None):
    if not answer.strip() or not contexts:
        return {"status": "not_applicable", "score": None, "reason": "missing_answer_or_context"}
    try:
        if metric_factory is None:
            from ragas import SingleTurnSample
            from ragas.llms import LangchainLLMWrapper
            from ragas.metrics import Faithfulness
    except ImportError:
        return {"status": "unavailable", "score": None, "reason": "install_evaluation_extra"}
    trace = RequestTrace()
    token = CURRENT_TRACE.set(trace)
    result = None
    try:
        evaluator = model.model_copy(update={"callbacks": [TraceCallbacks(trace, "semantic_judge")]})
        if metric_factory is None:
            metric = Faithfulness(llm=LangchainLLMWrapper(evaluator))
            sample = SingleTurnSample(user_input=question, response=answer, retrieved_contexts=contexts)
        else:
            metric, sample = metric_factory(evaluator, question, answer, contexts)
        score = float(await asyncio.wait_for(metric.single_turn_ascore(sample), timeout))
        if not math.isfinite(score) or not 0 <= score <= 1:
            raise ValueError("Invalid judge score")
        result = {"status": "ok", "score": score, "metric": "ragas_faithfulness"}
    except Exception as error:
        result = {"status": "error", "score": None, "error_type": type(error).__name__}
    finally:
        trace.finish()
        CURRENT_TRACE.reset(token)
    return {**result, "trace": trace.export()}
