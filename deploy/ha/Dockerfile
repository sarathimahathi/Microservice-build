FROM postgres:17
RUN apt-get update && apt-get install -y --no-install-recommends patroni python3-etcd etcd-server curl \
    && rm -rf /var/lib/apt/lists/*
COPY patroni.yml /etc/patroni.yml
COPY start.sh /start.sh
ENTRYPOINT ["sh","/start.sh"]
