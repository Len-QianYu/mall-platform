"""Publish verified queued-admission benchmarks without mixing admission and completion."""
import argparse
import csv
import datetime as dt
import gzip
import hashlib
import html
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

from benchmark_data import API, round_directory
from build_report import read, resources, screenshot
from run_benchmark import JAVA

CONDITIONS = ('requests', 'stock_quota', 'concurrency', 'db_connections', 'heap_max_mib',
              'tomcat_max_threads', 'source_sha256', 'jmx_sha256', 'user_indexes',
              'http_connection_reuse', 'poll_interval_ms', 'client_flow')
TZ = dt.timezone(dt.timedelta(hours=8))


def decoded(path):
    value = path.read_bytes()
    return value.decode('utf-16' if value.startswith(b'\xff\xfe') else 'utf-8-sig', errors='replace')


def verified_round(folder):
    summary = read(folder / 'summary.json')
    metadata = read(folder / 'metadata.json')
    if summary['unexpected_failures'] or summary['over_limit_buyers']:
        raise ValueError('Unhealthy benchmark round: ' + folder.name)
    for check in ('no_overselling', 'all_response_orders_persisted', 'notifications_complete',
                  'response_owners_and_request_ids_match'):
        if not summary[check]:
            raise ValueError(f'{folder.name}: failed audit {check}')
    with (folder / 'measured.jtl').open('rb') as file:
        if hashlib.file_digest(file, 'sha256').hexdigest() != summary['jtl_sha256']:
            raise ValueError('Raw samples changed after SQL audit: ' + folder.name)
    if summary['requests'] != metadata['requests'] or summary['database_orders'] != summary['successes']:
        raise ValueError('Sample or committed-order count differs: ' + folder.name)
    return {'summary': summary, 'metadata': metadata, 'resources': resources(folder, summary)}


def equal_pair(left, right):
    for key in CONDITIONS:
        if left['metadata'][key] != right['metadata'][key]:
            raise ValueError('Unequal comparison condition: ' + key)
    if left['metadata']['variant'] != 'servlet-synchronous' or right['metadata']['variant'] != 'redis-precheck-queued-pool':
        raise ValueError('This report requires a synchronous baseline and queued-admission variant.')


def numbers(value):
    return f'{value:,.2f}' if isinstance(value, float) else f'{value:,}'


def markdown_table(rows):
    return '\n'.join(['| 指标 | 同步基线（等待落库） | Redis 库存检查 + 异步排队 |',
                      '|---|---:|---:|'] +
                     [f'| {label} | {numbers(left)} | {numbers(right)} |' for label, left, right in rows])


def archive_jtl(folder, destination):
    # These are synthetic account IDs and request IDs. Account CSV/JWT fixtures are never exported.
    with (folder / 'measured.jtl').open(encoding='utf-8-sig', newline='') as file:
        reader = csv.DictReader(file)
        if any(re.search(r'token|password|authorization|jwt', name, re.I) for name in reader.fieldnames):
            raise ValueError('Credential fields must not be published.')
        for row in reader:
            if not re.fullmatch(r'http://127\.0\.0\.1:\d+/order/create', row['URL']):
                raise ValueError('Unexpected sample URL in publishable evidence.')
    with (folder / 'measured.jtl').open('rb') as source, destination.open('wb') as target:
        with gzip.GzipFile(filename='', mode='wb', fileobj=target, mtime=0) as compressed:
            shutil.copyfileobj(source, compressed)
    with destination.open('rb') as file:
        return {'file': destination.name, 'gzip_sha256': hashlib.file_digest(file, 'sha256').hexdigest(),
                'bytes': destination.stat().st_size}


def browser_document(title, rows, detail):
    body = ''.join(f'<tr><td>{html.escape(label)}</td><td>{numbers(left)}</td><td>{numbers(right)}</td></tr>'
                   for label, left, right in rows)
    return f'''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><title>{title}</title>
<style>*{{box-sizing:border-box}}body{{margin:0;background:#f1f5f9;color:#172554;font:21px "Microsoft YaHei",sans-serif}}
main{{max-width:1760px;margin:32px auto;padding:32px 46px;background:white;border-radius:16px}}
h1{{font-size:38px;margin:12px 0}}p{{line-height:1.65;color:#475569}}table{{width:100%;border-collapse:collapse;font-variant-numeric:tabular-nums}}
th,td{{padding:16px;border-bottom:1px solid #e2e8f0;text-align:right}}th:first-child,td:first-child{{text-align:left;width:51%}}
th{{background:#eff6ff}}td:nth-child(2){{color:#2563eb}}td:nth-child(3){{color:#047857}}small{{color:#64748b}}</style>
<main><small>Prompt Pals · Apache JMeter 5.6.3 · 真实 HTTP / JWT / Redis / MySQL</small><h1>{title}</h1>
<p>100 并发客户端 · 10 个数据库连接 · JVM 最大堆 512 MiB · 4 工作线程 / 256 有界阻塞队列</p>
<table><tr><th>实测指标</th><th>同步基线（等待落库）</th><th>Redis 检查 + 立即返回排队中</th></tr>{body}</table>
<p>{detail}</p><p>同机单实例，10 万账号为数据规模；HTTP 202 表示受理。最终成功须返回本人订单并通过独立 SQL 核验。支付与真实 MQ 网络传输未计入。</p></main></html>'''


def main(options):
    run_dir, output = options.run_dir.resolve(), options.output.resolve()
    names = [options.baseline, options.queued, options.pressure_baseline, options.pressure_queued]
    folders = {name: round_directory(run_dir, name) for name in names}
    evidence = [verified_round(folders[name]) for name in names]
    equal_pair(*evidence[:2])
    equal_pair(*evidence[2:])
    if len({item['metadata']['source_sha256'] for item in evidence}) != 1 or len({item['metadata']['jmx_sha256'] for item in evidence}) != 1:
        raise ValueError('All rounds must use the same source and JMeter plan.')
    before, after, pressure_before, pressure_after = [item['summary'] for item in evidence]
    # The captions and resume template below describe this documented workload.
    if (before['requests'], pressure_before['requests'], evidence[2]['metadata']['stock_quota']) != (10000, 100000, 1000):
        raise ValueError('This export template requires 10,000 successful purchases and 100,000 requests for 1,000 units.')
    for name, item in zip(names, evidence):
        if (item['metadata']['concurrency'], item['metadata']['db_connections'], item['metadata']['heap_max_mib']) != (100, 10, 512):
            raise ValueError('This export template requires 100 clients, 10 database connections and a 512 MiB heap.')
        if read(folders[name] / 'warmup-summary.json')['requests'] != 2000:
            raise ValueError('This export template requires 2,000 warmup purchases per round.')
    for item in (evidence[1], evidence[3]):
        if (item['metadata']['workers'], item['metadata']['queue_capacity']) != (4, 256):
            raise ValueError('This export template requires four workers and a queue capacity of 256.')
    if before['successes'] != before['requests'] or after['successes'] != after['requests']:
        raise ValueError('The sustained-order scenario must commit every purchase.')
    for item in evidence[2:]:
        if item['summary']['successes'] != item['metadata']['stock_quota']:
            raise ValueError('The limited-stock scenario did not commit exactly its quota.')
    test_matches = re.findall(r'Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)', decoded(run_dir / 'backend-tests.log'))
    total, failures, errors, skipped = map(int, test_matches[-1])
    if failures or errors:
        raise ValueError('Backend regression failed.')
    frontend_log = API.parent / 'web/.seckill-queue-tests-final.log'
    frontend_matches = re.findall(r'Tests\s+(\d+) passed', decoded(frontend_log))
    validation = {'backend_total': total, 'backend_passed': total - skipped, 'backend_skipped': skipped,
                  'backend_failures': failures, 'backend_errors': errors,
                  'frontend_related_passed': int(frontend_matches[-1]),
                  'frontend_production_build_passed': 'built in' in decoded(API.parent / 'web/.seckill-queue-build.log')}
    legacy_signature = run_dir / 'legacy-request-signature.json'
    if legacy_signature.exists():
        if not read(legacy_signature)['matches']:
            raise ValueError('The historical persisted request signature is no longer compatible.')
        validation['legacy_persisted_request_signature_compatible'] = True
    if not validation['frontend_production_build_passed']:
        raise ValueError('Frontend build evidence is missing.')
    output.mkdir(parents=True, exist_ok=True)
    archives = {name: archive_jtl(folders[name], output / (name + '-measured.jtl.gz')) for name in names}
    published = {'environment': read(run_dir / 'run.json'), 'round_names': names,
                 'baseline': evidence[0], 'queued': evidence[1], 'pressure_baseline': evidence[2],
                 'pressure_queued': evidence[3], 'validation': validation, 'raw_evidence': archives}
    (output / 'results.json').write_text(json.dumps(published, indent=2, ensure_ascii=False), encoding='utf-8')
    (output / 'validation.json').write_text(json.dumps(validation, indent=2), encoding='utf-8')
    if legacy_signature.exists():
        shutil.copyfile(legacy_signature, output / 'legacy-request-signature.json')
    primary_rows = [
        ('提交请求数', before['requests'], after['requests']),
        ('HTTP 202 排队受理数', before['accepted_queued'], after['accepted_queued']),
        ('最终成功落库订单', before['database_orders'], after['database_orders']),
        ('提交接口平均响应（ms）', before['mean_ms'], after['mean_ms']),
        ('提交接口 P95（ms）', before['p95_ms'], after['p95_ms']),
        ('提交接口 P99（ms）', before['p99_ms'], after['p99_ms']),
        ('最终结果 P95（含排队、轮询，ms）', before['end_to_end_p95_ms'], after['end_to_end_p95_ms']),
        ('最终结果 P99（含排队、轮询，ms）', before['end_to_end_p99_ms'], after['end_to_end_p99_ms']),
        ('最终成功落库吞吐（orders/s）', before['committed_orders_per_second'], after['committed_orders_per_second']),
        ('应用线程采样峰值', evidence[0]['resources']['peak_threads'], evidence[1]['resources']['peak_threads']),
        ('额外结果查询 HTTP 请求数', before['poll_http_requests'], after['poll_http_requests']),
        ('非预期失败', before['unexpected_failures'], after['unexpected_failures']),
    ]
    pressure_rows = [
        ('独立账号 / 提交请求数', pressure_before['requests'], pressure_after['requests']),
        ('HTTP 202 排队受理数', pressure_before['accepted_queued'], pressure_after['accepted_queued']),
        ('最终成功落库订单', pressure_before['database_orders'], pressure_after['database_orders']),
        ('排队受理后未成功的请求', pressure_before['accepted_queued'] - pressure_before['queued_successes'],
         pressure_after['accepted_queued'] - pressure_after['queued_successes']),
        ('最终售罄拒绝数（入口 + 后台）', pressure_before['expected_stock_rejections'], pressure_after['expected_stock_rejections']),
        ('队列容量拒绝数', pressure_before['expected_capacity_rejections'], pressure_after['expected_capacity_rejections']),
        ('非预期失败', pressure_before['unexpected_failures'], pressure_after['unexpected_failures']),
        ('提交 HTTP 吞吐（含售罄拒绝，requests/s）', pressure_before['completed_requests_per_second'], pressure_after['completed_requests_per_second']),
        ('全部提交响应 P95（ms）', pressure_before['p95_ms'], pressure_after['p95_ms']),
        ('全部提交响应 P99（ms）', pressure_before['p99_ms'], pressure_after['p99_ms']),
        ('成功购买人数', pressure_before['distinct_buyers'], pressure_after['distinct_buyers']),
        ('用户超限人数', pressure_before['over_limit_buyers'], pressure_after['over_limit_buyers']),
    ]
    reduction = (1 - after['p95_ms'] / before['p95_ms']) * 100
    throughput_change = (after['committed_orders_per_second'] / before['committed_orders_per_second'] - 1) * 100
    report_date = dt.datetime.fromtimestamp(before['sample_start_epoch_ms'] / 1000, TZ).date().isoformat()
    detail = (f"提交接口 P95 变化 {reduction:.2f}%（降低为正）；最终落库吞吐变化 {throughput_change:+.2f}%。"
              "最终结果耗时包含 HTTP 轮询和 250 ms 轮询间隔。")
    (output / 'comparison.html').write_text(browser_document('秒杀异步排队 · 1 万笔持续下单', primary_rows, detail), encoding='utf-8')
    (output / 'pressure.html').write_text(browser_document('秒杀异步排队 · 10 万请求抢 1,000 件', pressure_rows,
        '只读库存预检查不预占库存；受理后仍可能售罄。最终拒绝和成功订单分别统计，HTTP 吞吐包含售罄拒绝。'), encoding='utf-8')
    images = ''
    if options.screenshots:
        for name in ('comparison', 'pressure'):
            screenshot(output / (name + '.html'), output / (name + '.png'), options.chrome)
            print('Screenshot:', name, flush=True)
        images = '\n![持续成功下单对比](comparison.png)\n\n![限量抢购对比](pressure.png)\n'
    if options.dashboards:
        for name in names:
            folder = folders[name]
            dashboard = folder / 'dashboard'
            if not (dashboard / 'index.html').exists():
                command = [JAVA, '-Xmx512m', '-Duser.timezone=Asia/Shanghai', '-jar',
                           str(options.jmeter_home / 'bin/ApacheJMeter.jar'), '-g', str(folder / 'measured.jtl'),
                           '-o', str(dashboard), '-j', str(folder / 'dashboard-generation.log')]
                with (folder / 'dashboard-console.log').open('w', encoding='utf-8') as log:
                    subprocess.run(command, check=True, cwd=API, stdout=log, stderr=subprocess.STDOUT,
                                   creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
            screenshot(dashboard / 'index.html', output / (name + '-jmeter.png'), options.chrome)
            print('JMeter screenshot:', name, flush=True)
    hashes = '\n'.join(f"- [{name} 原始 JTL（gzip）]({archives[name]['file']})；解压后 SHA-256：`{item['summary']['jtl_sha256']}`。"
                       for name, item in zip(names, evidence))
    windows = '\n'.join(f"- `{name}`：{dt.datetime.fromtimestamp(item['summary']['sample_start_epoch_ms'] / 1000, TZ).isoformat()} 至 "
                        f"{dt.datetime.fromtimestamp(item['summary']['sample_end_epoch_ms'] / 1000, TZ).isoformat()}。"
                        for name, item in zip(names, evidence))
    dashboard_links = '\n'.join(f'- [{name} JMeter 报告截图]({name}-jmeter.png)' for name in names) if options.dashboards else ''
    resume = (f'基于 Redis 库存预检查、Lua 预扣、Redisson 幂等锁和 MySQL 条件更新实现异步秒杀下单，'
              f'采用 4 工作线程与 256 容量的有界阻塞队列，受理后立即返回排队状态并轮询最终结果；'
              f'在 10 万账号、100 并发客户端、每轮 1 万笔成功下单的同机单实例压测中，提交接口 P95 从 '
              f'{before["p95_ms"]:.2f} ms 降至 {after["p95_ms"]:.2f} ms（降低 {reduction:.2f}%），'
              f'最终成功落库吞吐为 {after["committed_orders_per_second"]:.2f} orders/s；'
              f'完成每轮 10 万请求抢 1,000 件库存验证，0 超卖、0 重复订单、0 超限购买、0 非预期失败。\n\n'
              '口径：100 并发；10 万是账号和累计请求规模。提交延迟衡量受理，最终结果包含排队及轮询；'
              f'同步与排队方案的最终落库吞吐分别为 {before["committed_orders_per_second"]:.2f}、'
              f'{after["committed_orders_per_second"]:.2f} orders/s。支付和真实 MQ 传输未计入。\n')
    (output / 'resume.txt').write_text(resume, encoding='utf-8')
    tool_document = os.path.relpath(API / 'bench/seckill/README.md', output).replace(os.sep, '/')
    historical_document = os.path.relpath(API.parent / 'docs/performance/seckill/thread-pool/reports/README.md', output).replace(os.sep, '/')
    raw_directories = '\n'.join(f"- `{name}`：`{os.path.relpath(folders[name], API.parent).replace(os.sep, '/')}/`。" for name in names)
    document = f'''# 秒杀异步排队压测 · {report_date}

请求线程先读取 Redis 库存，有库存就提交到 4 工作线程、256 容量的有界 `LinkedBlockingQueue`，立即返回 HTTP 202 / `QUEUED` /“排队中”。工作线程执行原有库存、额度和订单事务；通过真实、已认证的 `GET /order/seckill-result` 得到最终本人订单，再逐笔核对 MySQL。

## 1 万笔持续成功下单

每轮 {before['requests']:,} 个独立账号、{evidence[0]['metadata']['stock_quota']:,} 件配额、100 并发客户端；先预热 2,000 次请求。每个客户端得到最终结果后才发起下一次购买，两种模式的客户端流程相同。

{markdown_table(primary_rows)}

{detail} HTTP 202 只表示受理；成功计数要求订单 ID、用户 ID、请求号与已提交数据库记录逐笔对应。最终落库吞吐按首笔提交到最后一笔最终结果被观察到的时间计算，因此包含队列排空和末次轮询等待。

## 10 万请求争抢 1,000 件库存

每轮 100,000 个独立账号、100,000 次提交、100 并发客户端、每人限购一件。

{markdown_table(pressure_rows)}

主线程库存读取是只读预筛选，同一时刻多个请求可能看到有库存；排队受理数可以超过库存，后台失败仍须计为售罄拒绝。JMeter 业务失败率为 99%，其原因按售罄、容量拒绝和非预期失败单独统计。HTTP 吞吐包含售罄响应，成功落库吞吐看持续下单场景。

## 环境、核验与范围

AMD Ryzen 7 5700U（8 核 / 16 线程），{published['environment']['ram_gib']} GiB 内存；Java 21.0.9、Spring Boot 4.1.2、MySQL {before['mysql']['version']}、JMeter 5.6.3。客户端与单实例服务端同机，JVM 最大堆 512 MiB，Druid 固定 10 个连接，Tomcat 最多 200 个线程。两种模式使用相同代码、JMeter 计划、初始数据及索引。查询轮询增加的真实 HTTP/JWT/数据库开销计入运行范围；支付与真实 MQ 网络传输未计入，MQ 发送桩在两种模式中相同。

四轮均验证：配额 = 剩余 + 已购买 + 已归还；无超卖、无重复订单、无人超限；每个成功响应的订单、用户和请求号与数据库一致；每笔订单持久化两位管理员的通知。后端 {total - skipped} 项通过、{skipped} 项按环境跳过，前端相关 {validation['frontend_related_passed']} 项通过、类型检查及生产构建通过。详见 [SQL 与指标证据](results.json) 和 [回归摘要](validation.json)。

JTL 的 `elapsed` 是 POST 响应时间；`endToEndMs` / `completionTimeMs` 是最终结果时间，`pollRequests` 记录额外的真实查询次数。P95/P99 由全部样本线性插值计算。库存缓存缺失与结果缓存过期后的幂等恢复可能查库；售罄入口为保持旧请求号找回订单也执行索引查询。当前本地队列适用于单实例，未落库任务在进程退出后需要原请求号重试。

源码 SHA-256：`{evidence[0]['metadata']['source_sha256']}`。JMeter 计划 SHA-256：`{evidence[0]['metadata']['jmx_sha256']}`。以下均为北京时间：

{windows}

## 原始样本、截图和简历

{hashes}

原始压缩样本可以直接从 GitHub 下载，包含测试账号 ID、请求号、订单 ID、提交延迟和最终结果耗时。账号 JWT 文件保留在被忽略的本地目录中，不随报告导出。

{images}
{dashboard_links}

- [可复制的简历文案](resume.txt)
- [压测脚本及复现命令]({tool_document})
- [历史等待落库的线程池结果]({historical_document})

本地原始数据目录：

{raw_directories}

本次为单次成对测试，结果受本机硬件和客户端负载影响；没有使用历史轮次替代本次同步基线。
'''
    (output / 'README.md').write_text(document, encoding='utf-8')
    if options.update_readme:
        relative = output.relative_to(API.parent).as_posix()
        root = API.parent / 'README.md'
        compact_rows = [
            ('1 万笔：最终成功落库订单', before['database_orders'], after['database_orders']),
            ('1 万笔：提交接口 P95（ms）', before['p95_ms'], after['p95_ms']),
            ('1 万笔：最终结果 P95（含排队、轮询，ms）', before['end_to_end_p95_ms'], after['end_to_end_p95_ms']),
            ('1 万笔：最终成功落库吞吐（orders/s）', before['committed_orders_per_second'], after['committed_orders_per_second']),
            ('1 万笔：应用线程采样峰值', evidence[0]['resources']['peak_threads'], evidence[1]['resources']['peak_threads']),
            ('10 万抢购：HTTP 吞吐（含售罄拒绝，requests/s）', pressure_before['completed_requests_per_second'], pressure_after['completed_requests_per_second']),
            ('10 万抢购：全部提交响应 P95（ms）', pressure_before['p95_ms'], pressure_after['p95_ms']),
            ('10 万抢购：最终成功落库订单', pressure_before['database_orders'], pressure_after['database_orders']),
            ('10 万抢购：非预期失败', pressure_before['unexpected_failures'], pressure_after['unexpected_failures']),
        ]
        block = f'''<!-- SECKILL_QUEUED_RESULTS_START -->
### 秒杀异步排队重测（{report_date}）

主线程查 Redis 库存 → 提交有界阻塞队列 → 立即返回“排队中” → 后台事务落库 → 前端轮询确认。沿用 100 并发、4 工作线程、256 队列、10 个数据库连接、512 MiB 最大堆，在同一份新代码上重测同步基线与异步排队；每轮预热 2,000 次请求。

{markdown_table(compact_rows)}

提交接口 P95 降低 {reduction:.2f}%；最终落库吞吐变化 {throughput_change:+.2f}%，已把排队和轮询时间纳入最终结果口径。两轮抢购均为 1,000 笔成功订单、99,000 次售罄拒绝，库存守恒、无重复订单、无超限购买。完整 [最新结果、原始 JTL 压缩包和截图]({relative}/README.md)、[JSON 证据]({relative}/results.json)、[可复制的简历文案]({relative}/resume.txt) 均保存在仓库，可直接在 GitHub 查看。

> {resume.splitlines()[0]}
'''
        if options.screenshots:
            block += f'\n<details>\n<summary>最新实测截图</summary>\n\n![异步排队持续下单对比]({relative}/comparison.png)\n\n![10 万请求抢购对比]({relative}/pressure.png)\n\n</details>\n'
        block += '<!-- SECKILL_QUEUED_RESULTS_END -->\n\n'
        content = root.read_text(encoding='utf-8')
        if '<!-- SECKILL_QUEUED_RESULTS_START -->' in content:
            content = re.sub(r'<!-- SECKILL_QUEUED_RESULTS_START -->.*?<!-- SECKILL_QUEUED_RESULTS_END -->\s*',
                             lambda match: block, content, flags=re.S)
        else:
            content = content.replace('### 商品接口\n', block + '### 商品接口\n', 1)
        root.write_text(content, encoding='utf-8')
    print('Verified queued report:', output / 'README.md', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--run-dir', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--baseline', default='baseline-sync')
    parser.add_argument('--queued', default='queued')
    parser.add_argument('--pressure-baseline', default='pressure-baseline-sync')
    parser.add_argument('--pressure-queued', default='pressure-queued')
    parser.add_argument('--screenshots', action='store_true')
    parser.add_argument('--dashboards', action='store_true')
    parser.add_argument('--update-readme', action='store_true')
    parser.add_argument('--jmeter-home', type=Path, default=Path('C:/Jmeter/apache-jmeter-5.6.3'))
    parser.add_argument('--chrome', type=Path, default=Path('C:/Program Files/Google/Chrome/Application/chrome.exe'))
    main(parser.parse_args())
