import asyncio
import json
from hashlib import sha256
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient
from api import main
from clients import telemetry
from clients.telemetry import CURRENT_TRACE, RequestTrace, TraceCallbacks, api_call, trace_step
from eval.prechange import baseline_eligible
from eval.provenance import source_fingerprint
from prompts.registry import PromptRegistry, active_references, get_prompt, prompt_scope
from test_main import upstream, completion, tool_call


def test_prompt_history_is_retrievable_and_in_place_edits_are_rejected(tmp_path):
    entries = []
    for version, text in [('v1', 'original instructions'), ('v2', 'reviewed instructions')]:
        (tmp_path / f'agent.{version}.txt').write_text(text)
        entries.append({'name': 'agent', 'version': version, 'file': f'agent.{version}.txt', 'sha256': sha256(text.encode()).hexdigest()})
    manifest = {'schema_version': 1, 'active': {'agent': 'v2'}, 'prompts': entries}
    (tmp_path / 'manifest.json').write_text(json.dumps(manifest))
    registry = PromptRegistry(tmp_path)
    assert registry.get('agent').text == 'reviewed instructions'
    assert registry.get('agent', 'v1').text == 'original instructions'
    (tmp_path / 'agent.v1.txt').write_text('silently changed')
    with pytest.raises(ValueError, match='create a new version'):
        PromptRegistry(tmp_path)
    manifest['prompts'][0]['file'] = '../outside.txt'
    (tmp_path / 'manifest.json').write_text(json.dumps(manifest))
    with pytest.raises(ValueError, match='inside the registry'):
        PromptRegistry(tmp_path)


@pytest.mark.asyncio
async def test_prompt_versions_and_trace_parents_are_isolated_between_concurrent_requests(capsys):
    async def request(name):
        trace = RequestTrace()
        trace.terminal = True
        token = CURRENT_TRACE.set(trace)
        try:
            with trace_step('agent.run'), prompt_scope(name):
                await asyncio.sleep(0)
                callback = TraceCallbacks(trace)
                await callback.on_chat_model_start({}, [['PRIVATE_RUNTIME_PROMPT']], run_id=name)
                await callback.on_llm_end(SimpleNamespace(generations=[]), run_id=name)
            trace.finish()
            return trace.number, trace.export()
        finally:
            CURRENT_TRACE.reset(token)
    (agent_number, agent), (summary_number, summary) = await asyncio.gather(request('agent'), request('history_summary'))
    assert agent_number != summary_number
    assert agent['prompt_versions'] == [get_prompt('agent').reference()]
    assert summary['prompt_versions'] == [get_prompt('history_summary').reference()]
    assert active_references() == []
    for trace in (agent, summary):
        assert trace['spans'][1]['parent_span_id'] == trace['spans'][0]['span_id']
        assert 'PRIVATE_RUNTIME_PROMPT' not in json.dumps(trace)
    text = capsys.readouterr().out
    assert f'[提示] #{agent_number} agent 版本' in text
    assert f'[提示] #{summary_number} history_summary 版本' in text
    assert f'trace {agent["trace_id"]}' in text and f'trace {summary["trace_id"]}' in text
    assert 'PRIVATE_RUNTIME_PROMPT' not in text


@pytest.mark.asyncio
async def test_blocked_tool_steps_and_api_children_keep_their_relationship():
    trace = RequestTrace()
    token = CURRENT_TRACE.set(trace)
    try:
        with trace_step('agent.run'):
            with trace_step('tool.dispatch', {'tool': 'list_my_orders'}) as step:
                await api_call('GET', '/order', {}, asyncio.sleep(0, result={}))
                step.record({'ok': False, 'code': 'AUTH_REQUIRED'})
            with pytest.raises(asyncio.CancelledError):
                with trace_step('cancelled.operation'):
                    raise asyncio.CancelledError()
        trace.finish()
    finally:
        CURRENT_TRACE.reset(token)
    exported = trace.export()
    assert [span['sequence'] for span in exported['spans']] == [1, 2, 3, 4]
    assert exported['spans'][1]['status'] == 'blocked'
    assert exported['spans'][2]['parent_span_id'] == exported['spans'][1]['span_id']
    assert exported['spans'][3]['status'] == 'cancelled'
    assert exported['spans'][1]['result_summary']['code'] == 'AUTH_REQUIRED'


def test_export_preserves_the_configured_span_budget_and_reports_dropped_records():
    trace = RequestTrace(max_spans=100)
    for index in range(105):
        key = trace.begin('step', f'operation.{index}')
        trace.end(key)
    trace.finish()
    assert len(trace.export()['spans']) == 100
    assert trace.export()['dropped_spans'] == 5


def test_terminal_logs_show_actual_stages_duration_and_safe_tool_results(capsys, monkeypatch):
    trace = RequestTrace()
    trace.terminal = True
    tool = trace.begin('tool', 'search_knowledge', {'query': 'PRIVATE_QUERY'})
    monkeypatch.setattr(trace, 'elapsed', lambda: 1200.0)
    trace.end(tool, result={'ok': True, 'answer': 'PRIVATE_ANSWER'})
    model = trace.begin('model', 'chat_model')
    trace.end(model, usage={'total_tokens': 42})
    trace.text('PRIVATE_ANSWER')
    trace.finish()
    text = capsys.readouterr().out
    assert f'[工具] #{trace.number} search_knowledge -> 成功' in text
    assert f'[追踪] #{trace.number} 检索 -> 生成 -> 回答 | 成功 1.20s' in text
    assert 'Token 42' in text
    assert 'PRIVATE_QUERY' not in text and 'PRIVATE_ANSWER' not in text


@pytest.mark.asyncio
async def test_terminal_prompt_versions_report_initial_version_and_actual_changes(capsys, monkeypatch):
    monkeypatch.setattr(telemetry, 'PROMPT_VERSIONS', {})
    trace = RequestTrace()
    trace.terminal = True
    callback = TraceCallbacks(trace)
    for version in ('v12', 'v13'):
        monkeypatch.setattr(telemetry, 'active_references', lambda: [{'name': 'agent', 'version': version}])
        await callback.on_chat_model_start({}, [], run_id=version)
        await callback.on_llm_end(SimpleNamespace(generations=[]), run_id=version)
    text = capsys.readouterr().out
    assert f'[提示] #{trace.number} agent 版本 v12\n' in text
    assert '版本 v12 -> v13' in text


def test_terminal_logs_preserve_blocked_failed_and_cancelled_outcomes(capsys):
    trace = RequestTrace()
    trace.terminal = True
    trace.end(trace.begin('step', 'tool.dispatch', {'tool': 'list_my_orders'}),
        result={'ok': False, 'code': 'TOOL_DISABLED'})
    trace.end(trace.begin('tool', 'search_products'), error=TimeoutError('PRIVATE_ERROR'))
    trace.end(trace.begin('tool', 'get_product_detail'), result={'ok': False, 'code': 'JAVA_TIMEOUT'})
    trace.begin('tool', 'search_knowledge')
    trace.outcome = 'cancelled'
    trace.finish()
    text = capsys.readouterr().out
    assert 'list_my_orders -> 阻止（TOOL_DISABLED）' in text
    assert 'search_products -> 失败（TimeoutError）' in text
    assert 'get_product_detail -> 失败（JAVA_TIMEOUT）' in text
    assert 'search_knowledge -> 取消' in text
    assert '| 取消' in text
    assert 'PRIVATE_ERROR' not in text


@pytest.mark.parametrize('error_type', [BrokenPipeError, ValueError])
def test_closed_terminal_does_not_interrupt_trace_completion(monkeypatch, error_type):
    def closed(*args, **kwargs):
        raise error_type('closed terminal')
    monkeypatch.setattr('builtins.print', closed)
    trace = RequestTrace()
    trace.terminal = True
    trace.end(trace.begin('tool', 'search_products'))
    trace.finish()
    assert trace.duration_ms is not None and not trace.active


def test_prechange_requires_a_complete_source_bound_assessment():
    units = {'tests': 228, 'failures': 1, 'errors': 0, 'skipped': 2}
    summary = {'scheduled_cases': 7, 'executed_cases': 7, 'unexecuted_cases': 0}
    assert baseline_eligible(1, units, 0, {}, summary, 'same', 'same')
    assert not baseline_eligible(0, units, 0, {}, summary, 'before', 'changed')
    assert not baseline_eligible(0, {**units, 'errors': 1}, 0, {}, summary, 'same', 'same')
    assert not baseline_eligible(0, units, 2, {'stopped_reason': 'consecutive_service_errors'}, summary, 'same', 'same')
    assert not baseline_eligible(0, units, 0, {}, {**summary, 'executed_cases': 5, 'unexecuted_cases': 2}, 'same', 'same')


def test_source_fingerprint_includes_prompt_versions_but_not_secrets_or_reports(tmp_path):
    (tmp_path / 'prompts').mkdir()
    (tmp_path / 'prompts/agent.v1.txt').write_text('initial prompt')
    before = source_fingerprint(tmp_path)
    (tmp_path / '.env').write_text('PRIVATE_KEY=not-in-fingerprint')
    (tmp_path / 'eval/results').mkdir(parents=True)
    (tmp_path / 'eval/results/report.json').write_text('{}')
    assert source_fingerprint(tmp_path) == before
    (tmp_path / 'prompts/agent.v1.txt').write_text('updated prompt')
    assert source_fingerprint(tmp_path) != before


def test_real_chat_trace_links_tool_calls_to_steps_and_prompt_versions(upstream, monkeypatch, tmp_path, capsys):
    created = []
    def create_trace(*args, **kwargs):
        trace = RequestTrace(*args, **kwargs)
        created.append(trace)
        return trace
    monkeypatch.setattr(telemetry, 'RequestTrace', create_trace)
    upstream['completions'] = [completion('', tool_calls=[tool_call('list_product_categories', {})]), completion('PRIVATE_REPLY')]
    upstream['java_payloads']['product/categories'] = {'categories': ['GPT']}
    with TestClient(main.app) as client:
        from clients.observability import ObservabilityUpdate
        main.app.state.observability_control.update(ObservabilityUpdate(tracing_enabled=True))
        response = client.post('/chat', json={'message': 'PRIVATE_QUESTION'})
    assert response.status_code == 200
    trace = created[0].export()
    assert trace['trace_id'] == response.headers['x-chat-trace-id']
    assert {'identity.validate', 'context.prepare', 'agent.run', 'tool.dispatch', 'model.attempt'} <= {span['name'] for span in trace['spans']}
    by_id = {span['span_id']: span for span in trace['spans']}
    tool = next(span for span in trace['spans'] if span['kind'] == 'tool')
    assert by_id[tool['parent_span_id']]['name'] == 'tool.dispatch'
    assert any(ref['name'] == 'agent' and ref['version'] == 'v1' for ref in trace['prompt_versions'])
    text = capsys.readouterr().out
    assert 'PRIVATE_QUESTION' not in text and 'PRIVATE_REPLY' not in text
    assert '[工具]' in text and '[提示]' in text and '[追踪]' in text
    assert not (tmp_path / 'traces').exists()
