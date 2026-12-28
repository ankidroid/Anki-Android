with latest_resets as (
  select cid, max(id) as reset_id
  from revlog
  where type = 4 and ease = 0 and factor = 0
  group by cid
), eligible as (
  select
r.id, r.cid, c.nid,
case when c.odid != 0 then c.odid else c.did end as deck_id,
r.ease, r.time, r.type,
lag(r.type) over (partition by r.cid order by r.id) as previous_type
  from revlog r
  join cards c on c.id = r.cid
  left join latest_resets resets on resets.cid = r.cid
  where r.ease between 1 and 4
and r.type in (0, 1, 2, 3, 4, 5)
and not (r.type = 3 and r.factor = 0)
and r.id > coalesce(resets.reset_id, 0)
and r.id > (coalesce(
    (select case when json_valid(cast(rwkv_resets.val as text)) then
       case when json_type(cast(rwkv_resets.val as text), '$.after') = 'integer'
       then max(json_extract(cast(rwkv_resets.val as text), '$.after'), 0) end end
     from (select key, val from config
           where key >= 'rwkvHistoryReset_' and key < 'rwkvHistoryReset`' limit -1) rwkv_resets
     where rwkv_resets.key = 'rwkvHistoryReset_' || c.id),
    case when json_valid(c.data) then
      case when json_type(c.data, '$.rwkv_reset_after') = 'integer'
      then max(json_extract(c.data, '$.rwkv_reset_after'), 0) else 0 end else 0 end))
and r.id > ?1
), pending_restarts as (
  select e.cid
  from eligible e
  join cards c on c.id = e.cid
  where c.type = 0
), retained_starts as (
  select
cid,
coalesce(
  max(case when type = 0 and (previous_type is null or previous_type != 0) then id end),
  min(id)
) as start_id
  from eligible
  where cid not in (select cid from pending_restarts)
  group by cid
)
select e.id, e.cid, e.nid, e.deck_id, e.ease, e.time, e.type
from eligible e
join retained_starts s on s.cid = e.cid
where e.id >= s.start_id
order by e.id, e.cid
