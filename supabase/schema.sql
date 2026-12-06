-- ============================================================================
--  Owner Project Plans · Supabase 初始化脚本
--  在 Supabase Dashboard → SQL Editor 里整段执行（可重复执行，幂等）
--
--  ⚠️ 执行完之后还有一步必须手工做：
--     Dashboard → Database → Replication（Publication: supabase_realtime）
--     把 projects / versions / change_items / releases 四张表的 Realtime 开关打开。
--     这一步是 Supabase 控制台里的「复制」配置，无法通过本 SQL 自动完成，
--     没开的话 App 的 selectAsFlow() 不会收到任何推送，只能靠冷启动拉一次。
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 1. 表结构
-- ---------------------------------------------------------------------------

create table if not exists public.projects (
    id          uuid primary key default gen_random_uuid(),
    name        text        not null,
    description text        not null default '',
    -- 只允许三种状态，和客户端 ProjectStatus 枚举一一对应
    status      text        not null default 'active'
                check (status in ('active', 'maintaining', 'archived')),
    repo_url    text,
    sort_order  integer     not null default 0,
    updated_at  timestamptz not null default now()
);

create table if not exists public.versions (
    id          uuid primary key default gen_random_uuid(),
    project_id  uuid        not null
                references public.projects (id) on delete cascade,
    version     text        not null,
    released_at timestamptz not null default now(),
    notes       text
);

create table if not exists public.change_items (
    id         uuid primary key default gen_random_uuid(),
    version_id uuid not null
               references public.versions (id) on delete cascade,
    -- 更新日志的四个分组
    type       text    not null
               check (type in ('added', 'changed', 'fixed', 'removed')),
    content    text    not null,
    sort_order integer not null default 0
);

-- 下载包（一个版本可以有多个平台的产物）。Go 后端会把它一起同步到本地缓存。
create table if not exists public.releases (
    id           uuid primary key default gen_random_uuid(),
    version_id   uuid        not null
                 references public.versions (id) on delete cascade,
    platform     text        not null default 'android',
    url          text        not null,
    size_bytes   bigint      not null default 0,
    notes        text,
    published_at timestamptz not null default now(),
    updated_at   timestamptz not null default now()
);

-- 外键列建索引：Realtime 的过滤和级联删除都靠它
create index if not exists versions_project_id_idx on public.versions (project_id);
create index if not exists change_items_version_id_idx on public.change_items (version_id);
create index if not exists projects_sort_order_idx on public.projects (sort_order);
create index if not exists releases_version_id_idx on public.releases (version_id);

-- ---------------------------------------------------------------------------
-- 1.5 增量同步水位：Go 后端按 updated_at > last_sync 拉增量，
--     所以四张表都必须有 updated_at，并且由触发器自动维护（客户端不需要手写）。
-- ---------------------------------------------------------------------------

create or replace function public.touch_updated_at()
returns trigger
language plpgsql
as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

alter table public.versions     add column if not exists updated_at timestamptz not null default now();
alter table public.change_items add column if not exists updated_at timestamptz not null default now();

drop trigger if exists projects_touch_updated_at on public.projects;
create trigger projects_touch_updated_at
    before update on public.projects
    for each row execute function public.touch_updated_at();

drop trigger if exists versions_touch_updated_at on public.versions;
create trigger versions_touch_updated_at
    before update on public.versions
    for each row execute function public.touch_updated_at();

drop trigger if exists change_items_touch_updated_at on public.change_items;
create trigger change_items_touch_updated_at
    before update on public.change_items
    for each row execute function public.touch_updated_at();

drop trigger if exists releases_touch_updated_at on public.releases;
create trigger releases_touch_updated_at
    before update on public.releases
    for each row execute function public.touch_updated_at();

-- ---------------------------------------------------------------------------
-- 2. 行级安全（RLS）
--    访客（anon）只读，写入能力留给 authenticated / service_role
-- ---------------------------------------------------------------------------

alter table public.projects     enable row level security;
alter table public.versions     enable row level security;
alter table public.change_items enable row level security;
alter table public.releases     enable row level security;

-- 公开读：三个表最终都放宽为 true。
-- versions / change_items 本来可以顺着外键向 projects 追溯（见下方注释），
-- 但既然 projects 全表公开可读，追溯条件等价于 true，反而多一次 exists 子查询，
-- 所以这里直接用 using (true)。
drop policy if exists "Public read projects" on public.projects;
create policy "Public read projects"
    on public.projects
    for select
    to anon
    using (true);

drop policy if exists "Public read versions" on public.versions;
create policy "Public read versions"
    on public.versions
    for select
    to anon
    using (true);

drop policy if exists "Public read change_items" on public.change_items;
create policy "Public read change_items"
    on public.change_items
    for select
    to anon
    using (true);

drop policy if exists "Public read releases" on public.releases;
create policy "Public read releases"
    on public.releases
    for select
    to anon
    using (true);

-- 如果以后要把某些项目设成「私有」，把上面三条换成「向 projects 追溯」的写法：
--
-- create policy "Public read versions" on public.versions
--     for select to anon
--     using (exists (
--         select 1 from public.projects p
--         where p.id = versions.project_id and p.is_public = true
--     ));
--
-- create policy "Public read change_items" on public.change_items
--     for select to anon
--     using (exists (
--         select 1 from public.versions v
--         join public.projects p on p.id = v.project_id
--         where v.id = change_items.version_id and p.is_public = true
--     ));

-- 写入策略：MVP 阶段 App 里没有任何写入口，策略先留空（= 匿名不可写）。
-- 后续要么走 Dashboard 手工维护数据，要么用 service_role 的 Edge Function 写入：
--
-- create policy "Authenticated write projects" on public.projects
--     for all to authenticated
--     using (true) with check (true);
--
-- create policy "Authenticated write versions" on public.versions
--     for all to authenticated
--     using (true) with check (true);
--
-- create policy "Authenticated write change_items" on public.change_items
--     for all to authenticated
--     using (true) with check (true);

-- 显式授权（Supabase 默认已经 grant 给 anon/authenticated，这里写出来便于审计）
grant usage on schema public to anon, authenticated;
grant select on public.projects, public.versions, public.change_items, public.releases to anon, authenticated;

-- ---------------------------------------------------------------------------
-- 3. Realtime
--
--  ❗必读：Realtime 的开关在 Dashboard 里，不是 SQL：
--     Dashboard → Database → Replication → supabase_realtime → 勾选
--     public.projects / public.versions / public.change_items / public.releases
--
--  如果希望脚本化，也可以执行下面两句（等价于在控制台勾选），
--  但执行完请在 Dashboard 复核一遍状态，部分项目 / 套餐下需要控制台再确认：
--
--  alter publication supabase_realtime add table public.projects;
--  alter publication supabase_realtime add table public.versions;
--  alter publication supabase_realtime add table public.change_items;
--  alter publication supabase_realtime add table public.releases;
--
--  另外：Realtime 的 RLS 判断用的是连接用户身份（anon），
--  所以上面三条 select 策略必须存在，否则订阅能连上但收不到行数据。
-- ---------------------------------------------------------------------------

-- ---------------------------------------------------------------------------
-- 4. 示例数据（可直接删掉；保留的话 App 首次启动就有内容）
-- ---------------------------------------------------------------------------

insert into public.projects (id, name, description, status, repo_url, sort_order, updated_at) values
    ('11111111-1111-4111-8111-111111111111',
     'Owner Project Plans',
     '对外展示的项目看板：项目状态、版本与更新日志。数据来自 Supabase，改动实时推送到客户端。',
     'active',
     'https://github.com/TY-China/Owner_Project_Plans_APP',
     0,
     now() - interval '2 days'),
    ('22222222-2222-4222-8222-222222222222',
     'TY-China 官网',
     '品牌站与文档站，正在从旧框架迁移到新的静态生成方案。',
     'maintaining',
     null,
     1,
     now() - interval '9 days'),
    ('33333333-3333-4333-8333-333333333333',
     '旧版工具集',
     '历史上的内部脚本集合，已停止维护，仅作归档保留。',
     'archived',
     null,
     2,
     now() - interval '180 days')
on conflict (id) do nothing;

insert into public.versions (id, project_id, version, released_at, notes) values
    ('a1111111-1111-4111-8111-111111111111',
     '11111111-1111-4111-8111-111111111111',
     '1.0.0',
     now() - interval '2 days',
     '首个公开版本：双 Tab 结构、Realtime 同步、关于页。'),
    ('a1111111-1111-4111-8111-111111111112',
     '11111111-1111-4111-8111-111111111111',
     '0.9.0',
     now() - interval '20 days',
     '内测版，主要验证 Realtime 断线重连。'),
    ('a2222222-2222-4222-8222-222222222222',
     '22222222-2222-4222-8222-222222222222',
     '2.3.1',
     now() - interval '9 days',
     '修复移动端布局抖动。'),
    ('a3333333-3333-4333-8333-333333333333',
     '33333333-3333-4333-8333-333333333333',
     '0.4.2',
     now() - interval '180 days',
     '归档前最后一个版本。')
on conflict (id) do nothing;

insert into public.releases (id, version_id, platform, url, size_bytes, notes, published_at) values
    ('d1111111-1111-4111-8111-111111111111',
     'a1111111-1111-4111-8111-111111111111',
     'android',
     'https://github.com/TY-China/Owner_Project_Plans_APP/releases',
     16173566,
     'debug 构建，示例数据',
     now() - interval '2 days')
on conflict (id) do nothing;

insert into public.change_items (id, version_id, type, content, sort_order) values
    ('b1111111-1111-4111-8111-111111111111',
     'a1111111-1111-4111-8111-111111111111',
     'added', '项目卡片支持展开 / 折叠更新日志时间线', 0),
    ('b1111111-1111-4111-8111-111111111112',
     'a1111111-1111-4111-8111-111111111111',
     'added', '关于页新增「加入讨论群」入口（mqqwpa 协议）', 1),
    ('b1111111-1111-4111-8111-111111111113',
     'a1111111-1111-4111-8111-111111111111',
     'changed', '数据层改为 Room 缓存 + Supabase Realtime 推送', 2),
    ('b1111111-1111-4111-8111-111111111114',
     'a1111111-1111-4111-8111-111111111111',
     'fixed', '冷启动时先渲染缓存，避免白屏', 3),
    ('b1111111-1111-4111-8111-111111111115',
     'a1111111-1111-4111-8111-111111111112',
     'added', '接入 Realtime 订阅', 0),
    ('b1111111-1111-4111-8111-111111111116',
     'a1111111-1111-4111-8111-111111111112',
     'removed', '移除手动下拉刷新主流程', 1),
    ('b2222222-2222-4222-8222-222222222222',
     'a2222222-2222-4222-8222-222222222222',
     'fixed', '修复折叠屏下卡片高度计算错误', 0),
    ('b2222222-2222-4222-8222-222222222223',
     'a2222222-2222-4222-8222-222222222222',
     'changed', '状态标签改用 Miuix 语义色', 1),
    ('b3333333-3333-4333-8333-333333333333',
     'a3333333-3333-4333-8333-333333333333',
     'changed', '停止维护，仓库转为只读', 0)
on conflict (id) do nothing;
