{async evaluate(ctx){
 const s=await ctx.read('result'),p=ctx.params,now=ctx.now();
 const stale=!s.hasValue||s.quality!=='good'||now-s.timestamp>p.staleMs;
 // Unavailability must be observed continuously: a gap in evaluation (Talìa or host
 // restart) restarts the clock instead of counting the downtime as stale input.
 const continuous=Number.isFinite(ctx.state.seen)&&now-ctx.state.seen<=60000;
 ctx.state.seen=now;
 if(stale&&(ctx.state.since===undefined||!continuous))ctx.state.since=now;
 if(!stale)delete ctx.state.since;
 return {active:stale&&now-ctx.state.since>=300000,stage:'firing-a',severity:'warning',
  message:p.name+': '+(stale?'monitoring input unavailable; condition cannot be evaluated':'monitoring input recovered')};
}}
