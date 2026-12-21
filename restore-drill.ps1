# Use an isolated PostgreSQL container. The source databases are read only.
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$name = 'circle-check-' + [guid]::NewGuid().ToString('N')
$folder = Join-Path 'backups' $name
New-Item -ItemType Directory -Path $folder | Out-Null
function Invoke-CircleDocker {
    & docker @args
    if($LASTEXITCODE -ne 0){ throw 'Docker command failed' }
}
Invoke-CircleDocker run --rm -d --network none --name $name -e POSTGRES_PASSWORD=local-drill postgres:16-alpine
try {
    for($i=0;$i -lt 45;$i++){
        docker exec $name pg_isready -h localhost -U postgres | Out-Null
        if($LASTEXITCODE -eq 0){break}
        Start-Sleep 1
    }
    foreach($item in @('groups','activity','calls','identity')){
        $dump="/tmp/$name-$item.dump"
        Invoke-CircleDocker compose exec -T postgres pg_dump -U postgres -Fc -f $dump $item
        Invoke-CircleDocker compose cp "postgres:$dump" "$folder/$item.dump"
        Invoke-CircleDocker cp "$folder/$item.dump" "${name}:/tmp/file.dump"
        Invoke-CircleDocker exec $name createdb -U postgres $item
        Invoke-CircleDocker exec $name pg_restore -U postgres --no-owner --no-acl --exit-on-error -d $item /tmp/file.dump
        $table = @{groups='circles';activity='posts';calls='calls';identity='user_entity'}[$item]
        $sql = "select count(*) from $table"
        $before=Invoke-CircleDocker compose exec -T postgres psql -U postgres -d $item -Atc $sql
        $after=Invoke-CircleDocker exec $name psql -U postgres -d $item -Atc $sql
        if($before -ne $after){throw "Row count mismatch on $table"}
        Write-Output "$table restored with $after rows"
    }
} finally {
    docker stop $name | Out-Null
}
