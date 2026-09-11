"""Disposable Docker integration check; never connects to the operating database."""
from pathlib import Path
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parents[3]


def main():
    prefix = "weasel-fixture-it-" + uuid.uuid4().hex[:10]
    containers = []

    def docker(*args, check=True):
        result = subprocess.run(["docker", *map(str, args)], capture_output=True, text=True, encoding='utf-8')
        if check and result.returncode:
            raise RuntimeError(result.stderr or result.stdout)
        return result

    def start(suffix, *args):
        name = prefix + "-" + suffix
        docker("run", "-d", "--name", name, "--network", prefix, "--label", "purpose=" + prefix, *args)
        containers.append(name)
        return name

    docker("network", "create", "--label", "purpose=" + prefix, prefix)
    try:
        db = start("db", "-e", "POSTGRES_PASSWORD=fixture-only", "pgvector/pgvector:pg18")
        start("redis", "redis:8.2-alpine", "redis-server", "--requirepass", "fixture-only")
        runner = start("java", "-e", "LOAD_TEST_FIXTURE_ACK=YES", "-e", "DB_PROD_URL=jdbc:postgresql://" + db + "/postgres",
                       "-e", "DB_PROD_USERNAME=postgres", "-e", "DB_PROD_PASSWORD=fixture-only",
                       "-e", "REDIS_HOST=" + prefix + "-redis", "-e", "REDIS_PASSWORD=fixture-only",
                       "-e", "CHAT_ATTACHMENT_LOCAL_BASE_PATH=/tmp/fixture-storage",
                       "eclipse-temurin:21-jre", "sleep", "600")
        for _ in range(60):
            if docker("exec", db, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", check=False).returncode == 0:
                break
            time.sleep(1)
        else:
            raise RuntimeError("Disposable database did not become ready")

        def sql(command):
            return docker("exec", db, "psql", "-U", "postgres", "-At", "-v", "ON_ERROR_STOP=1", "-c", command).stdout.strip()

        docker("cp", ROOT / "weasel-core/src/main/resources/db/migration/V1__create_user_domain_tables.sql", db + ":/tmp/schema.sql")
        docker("exec", db, "psql", "-U", "postgres", "-v", "ON_ERROR_STOP=1", "-f", "/tmp/schema.sql")
        docker("cp", ROOT / "weasel-api/build/libs/weasel-load-fixture.jar", runner + ":/tmp/fixture.jar")

        def fixture(action, check=True):
            return docker("exec", runner, "java", "-jar", "/tmp/fixture.jar", action,
                          "integration-01", "4", "/tmp/accounts.json", check=check)

        fixture("provision")
        assert sql("select count(distinct google_sub) from user_account where role='ADMIN'") == "4"
        assert docker("exec", runner, "stat", "-c", "%a", "/tmp/accounts.json").stdout.strip() == "600"
        assert fixture("provision", check=False).returncode != 0, "Must not overwrite an existing manifest"
        sql("create table fixture_activity (user_id bigint references user_account(id)); insert into fixture_activity select min(id) from user_account")
        assert fixture("purge-empty", check=False).returncode != 0, "Must not purge accounts with activity"
        assert sql("select count(*) from user_account") == "4", "Deletion must roll back as one transaction"
        assert sql("select count(*) from user_credit_wallet") == "4"
        sql("delete from fixture_activity")
        fixture("purge-empty")
        assert sql("select count(*) from user_account") == "0"
        assert sql("select count(*) from user_credit_wallet") == "0"
        print("PASS: 4 distinct fixtures, 0600 manifest, duplicate refusal, FK rollback, exact empty cleanup")
        # Exercise actual search FK definitions, without importing market data or contacting external services.
        sql("create table market_symbol(id bigint primary key); create table kline_interval(code varchar(10) primary key)")
        for migration in ['V3__create_chat_tables.sql', 'V4__create_chart_search_tables.sql', 'V10__add_chart_search_analysis_image.sql']:
            docker('cp', ROOT / 'weasel-core/src/main/resources/db/migration' / migration, db + ':/tmp/search-schema.sql')
            docker('exec', db, 'psql', '-U', 'postgres', '-v', 'ON_ERROR_STOP=1', '-f', '/tmp/search-schema.sql')
        docker('exec', runner, 'mkdir', '-p', '/tmp/fixture-storage')

        def searches(action, check=True):
            return docker('exec', runner, 'java', '-jar', '/tmp/fixture.jar', action,
                          'integration-02', '4', '/tmp/search-accounts.json', check=check)

        searches('provision')
        owner = int(sql("select min(id) from user_account where google_sub like 'loadtest:integration-02:%'"))
        key = f'chat-attachments/2026/09/{owner}/11111111-1111-1111-1111-111111111111/display.jpg'
        sql(f"""insert into chat_thread(user_id,title,status,message_count,last_message_at,created_at,updated_at)
            values ({owner},'fixture','ACTIVE',2,now(),now(),now());
            insert into chat_message(thread_id,user_id,role,content,created_at)
            select id,{owner},'USER','fixture',now() from chat_thread where user_id={owner};
            insert into chat_attachment(message_id,type,storage_provider,storage_key,mime_type,file_size_bytes,created_at)
            select id,'IMAGE','LOCAL','{key}','image/jpeg',1,now() from chat_message where user_id={owner};
            insert into chart_search_request(user_id,thread_id,user_message_id,image_attachment_id,status,search_mode,
                asset_scope,instrument_type_scope,timeframe_mode,symbol_mode,result_limit,result_offset,created_at,updated_at)
            select {owner},m.thread_id,m.id,a.id,'RUNNING','IMAGE_ONLY','ANY_ASSET_CLASS','ANY','ANY_TIMEFRAME','ANY_SYMBOL',10,0,now(),now()
            from chat_attachment a join chat_message m on m.id=a.message_id where m.user_id={owner};
            insert into chart_search_result_set(search_request_id,result_count,results_json,created_at,updated_at)
            select id,0,'[]',now(),now() from chart_search_request where user_id={owner};""")
        assert searches('purge-search', check=False).returncode != 0, 'Active thread must block cleanup'
        sql(f"update chat_thread set status='DELETED' where user_id={owner}")
        assert searches('purge-search', check=False).returncode != 0, 'Active search must block cleanup'
        sql(f"update chart_search_request set status='SUCCEEDED' where user_id={owner}")
        docker('exec', runner, 'mkdir', '-p', '/tmp/fixture-storage/' + str(Path(key).parent).replace('\\', '/'))
        docker('exec', runner, 'touch', '/tmp/fixture-storage/' + key)
        assert searches('purge-search', check=False).returncode != 0, 'Existing file must block database deletion'
        assert sql('select count(*) from chart_search_request') == '1'
        docker('exec', runner, 'rm', '--', '/tmp/fixture-storage/' + key)
        searches('audit-search')
        sql(f'insert into fixture_activity values ({owner})')
        assert searches('purge-search', check=False).returncode != 0, 'Unrelated FK must roll back all search deletes'
        assert sql('select count(*) from chart_search_request') == '1'
        assert sql('select count(*) from chart_search_result_set') == '1'
        assert sql('select count(*) from chat_attachment') == '1'
        sql('delete from fixture_activity')
        # A non-fixture account and its active history must survive byte-for-byte.
        outsider = int(sql("""insert into user_account(google_sub,email,email_verified,nickname,name,status,role,
            last_login_at,created_at,updated_at) values ('unrelated-account','unrelated@example.invalid',true,
            'unrelated','unrelated','ACTIVE','USER',now(),now(),now()) returning id""").splitlines()[0])
        sql(f"""insert into user_credit_wallet(user_id,token_balance,version,created_at,updated_at)
            values ({outsider},123,0,now(),now());
            insert into chat_thread(user_id,title,status,message_count,last_message_at,created_at,updated_at)
            values ({outsider},'unrelated','ACTIVE',1,now(),now(),now());
            insert into chat_message(thread_id,user_id,role,content,created_at)
            select id,{outsider},'USER','keep me',now() from chat_thread where user_id={outsider};""")
        preserved = {}
        for table in ['user_account', 'user_credit_wallet', 'chat_thread', 'chat_message']:
            column = 'id' if table == 'user_account' else 'user_id'
            query = f'select row_to_json(t)::text from {table} t where {column}={outsider}'
            preserved[query] = sql(query)
        searches('purge-search')
        for table in ['user_account', 'user_credit_wallet', 'chat_thread', 'chat_message', 'chat_attachment',
                      'chart_search_request', 'chart_search_result_set']:
            expected = '1' if table in ['user_account', 'user_credit_wallet', 'chat_thread', 'chat_message'] else '0'
            assert sql('select count(*) from ' + table) == expected, table
        for query, original in preserved.items():
            assert sql(query) == original, 'Unrelated operating data must remain unchanged'
        print('PASS: search cleanup rejects active state/files, rolls back FK failures, and preserves unrelated data')
    finally:
        for name in reversed(containers):
            docker("rm", "-f", "-v", name, check=False)
        docker("network", "rm", prefix, check=False)


if __name__ == "__main__":
    main()
