"""Summarize completed isolation measurements; never accesses the DB."""
from pathlib import Path
import csv,json,re
root=Path(__file__).resolve().parents[2]
e=root/'weasel-batch/benchmark/results/2026-09-14'
inputs=[('기존 설정·범위별 8/4',root/'weasel-batch/benchmark/results/2026-09-13/optimized'),('기존 설정·범위별 8/5',e/'optimized-repeat'),('확대 설정·종목별 8/6',e/'cache8g-symboltx-w8'),('확대 설정·범위별 8/8',e/'isolate-cache8g-range'),('기존 설정·종목별 8/9',e/'isolate-cache128m-symbol')]
runs=[]
for label,p in inputs:
    result=Path(str(p)+'-result.txt').read_text(encoding='utf-8-sig')
    counts={k:int(v) for k,v in re.findall(r'(\w+)=(\d+)(?=[,\]])',result)}
    with Path(str(p)+'-timings.csv').open(encoding='utf-8-sig') as f: timings={x['stage']:{'calls':int(x['calls']),'inclusive':float(x['inclusiveSeconds']),'exclusive':float(x['exclusiveSeconds'])} for x in csv.DictReader(f)}
    settings=dict(x.split('=',1) for x in Path(str(p)+'-settings.txt').read_text(encoding='utf-8-sig').splitlines() if '=' in x)
    wall=float(re.search(r'wallSeconds=([\d.]+)',result)[1])
    runs.append(dict(label=label,wall=wall,counts=counts,timings=timings,settings=settings))
rows=[]
def row(name,values): rows.append('| '+name+' | '+' | '.join(str(v) for v in values)+' |')
row('항목',[r['label'] for r in runs]); row('---',['---:']*len(runs))
row('전체 실제 경과 초',[f"{r['wall']:.3f}" for r in runs])
for label,key in [('원본 캔들','sourceCandleRowCount'),('파생봉','aggregatedRowCount'),('생성 벡터','generatedFeatureCount'),('완료 종목','completedSymbolCount'),('실패 종목','failedSymbolCount')]:row(label,[f"{r['counts'][key]:,}" for r in runs])
row('합계 처리 건수',[f"{sum(r['counts'][k] for k in ('sourceCandleRowCount','aggregatedRowCount','generatedFeatureCount')):,}" for r in runs])
for label,stage in [('소스 준비 확인','DailyKlineSourceReadinessService.check'),('ZIP 다운로드','BinanceZipDownloader.download'),('CSV 파싱','BinanceKlineZipParser.parse'),('원본 검증','BinanceKlineCandleValidator.validate'),('원본 DB 저장','BinanceKlineCandleWriter.upsertAll'),('저장 건수 확인','BinanceKlineCandleWriter.countBySourceFileId'),('파생봉 집계·저장','KlineCandleAggregationService.aggregate'),('기존 벡터 키 조회','ChartWindowFeatureWriter.containsExactly'),('벡터 계산','ChartWindowFeatureCalculator.calculate')]:row(label+' 초',[f"{r['timings'][stage]['inclusive']:.3f}" for r in runs])
row('벡터 DB 저장·커밋 초',[f"{r['timings'].get('ChartWindowFeatureSymbolWriter.replaceAll',r['timings']['ChartWindowFeatureWriter.replaceAll'])['inclusive']:.3f}" for r in runs])
row('범위별 쓰기 호출',[f"{r['timings']['ChartWindowFeatureWriter.replaceAll']['calls']:,}" for r in runs])
row('실제 벡터 커밋 횟수',[r['timings'].get('FeatureTransaction.committed',{}).get('calls','미계측') for r in runs])
row('커밋 단계 누적 초',[f"{r['timings']['FeatureTransaction.committed']['inclusive']:.3f}" if 'FeatureTransaction.committed' in r['timings'] else '미계측' for r in runs])
row('슬롯 대기·진입 누적 초',[f"{r['timings']['ChartWindowFeatureWriteCoordinator.replaceAll']['exclusive']:.3f}" if 'ChartWindowFeatureWriteCoordinator.replaceAll' in r['timings'] else '해당 없음' for r in runs])
for r in runs:
    r['change_pct_vs_0804']=(r['wall']/runs[0]['wall']-1)*100
    r['change_pct_vs_0805']=(r['wall']/runs[1]['wall']-1)*100
(e/'isolation-comparison.json').write_text(json.dumps(runs,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
(root/'build/benchmark/isolation-comparison.md').write_text('\n'.join(rows)+'\n',encoding='utf-8')
print('\n'.join(rows))
print(json.dumps([{k:r[k] for k in ('label','wall','change_pct_vs_0804','change_pct_vs_0805')} for r in runs],ensure_ascii=False,indent=2))
