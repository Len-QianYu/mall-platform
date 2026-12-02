"""真实 Java/MySQL 与模型的会话恢复、摘要验证；临时账号由专用工具准备并清理。"""
import json
import os
import time
from pathlib import Path
from uuid import uuid4
import httpx
import pytest
from fastapi.testclient import TestClient
from api.main import app, JavaSettings
from clients.memory import MemorySettings
from retrieval.knowledge import KnowledgeSettings


@pytest.mark.skipif(os.getenv("MEMORY_LIVE_TESTS")!="true",reason="Real model calls and temporary database records are opt-in")
def test_conversation_survives_python_restart_and_summarizes_older_messages():
    credentials=json.loads((Path(__file__).resolve().parents[1]/"api/target/memory-smoke.json").read_text())
    with httpx.Client(base_url=str(JavaSettings().api_base_url),timeout=20,trust_env=False) as java:
        login=java.post("/login",json={"username":credentials["username"],"password":credentials["password"],"role":"user"})
        assert login.status_code==200
        payload=login.json()["payload"]
        headers={"Authorization":"Bearer "+payload["token"]}
        memory_key=MemorySettings().service_token.get_secret_value() or KnowledgeSettings().knowledge_service_token.get_secret_value()
        internal={**headers,"X-Memory-Token":memory_key}
        with TestClient(app) as python:
            first=python.post("/chat",headers=headers,json={"message":"我叫小明，预算200元，请记住这两点。","request_id":str(uuid4())})
        assert first.status_code==200
        conversation=first.json()["conversation_id"]
        with TestClient(app) as python:
            restored=python.post("/chat",headers=headers,json={"message":"我叫什么名字？我的预算是多少？只回答这两点。","conversation_id":conversation,"request_id":str(uuid4())})
        assert restored.status_code==200
        assert "小明" in restored.json()["reply"] and "200" in restored.json()["reply"]
        # 开发模型存在分钟级调用限制，隔开恢复测试与摘要+回答的两次真实调用。
        time.sleep(60)
        for index in range(10):
            request=str(uuid4())
            start=java.post("/internal/ai/conversations/start",headers=internal,json={"conversationId":conversation,"requestId":request,"message":f"第{index+1}轮普通聊天"})
            assert start.status_code==200
            token=start.json()["payload"]["leaseToken"]
            saved=java.post(f"/internal/ai/conversations/{conversation}/turns/{request}/finish",headers=internal,
                json={"leaseToken":token,"content":"收到","sources":[],"status":"COMPLETED"})
            assert saved.status_code==200
        with TestClient(app) as python:
            recalled=python.post("/chat",headers=headers,json={"message":"请根据先前聊天告诉我，我叫什么名字，预算是多少？","conversation_id":conversation,"request_id":str(uuid4())})
        assert recalled.status_code==200, recalled.json().get("detail")
        assert "小明" in recalled.json()["reply"] and "200" in recalled.json()["reply"]
        request=str(uuid4())
        check=java.post("/internal/ai/conversations/start",headers=internal,json={"conversationId":conversation,"requestId":request,"message":"核对摘要"})
        assert check.status_code==200
        context=check.json()["payload"]
        assert context["summaryThroughTurn"]>=1 and "小明" in context["summary"] and "200" in context["summary"]
        java.post(f"/internal/ai/conversations/{conversation}/turns/{request}/finish",headers=internal,
            json={"leaseToken":context["leaseToken"],"content":"","sources":[],"status":"STOPPED"}).raise_for_status()
