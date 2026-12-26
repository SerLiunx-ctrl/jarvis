"""在隔离测试应用中验证知识库列表、检索、原文定位和 Excel 求和。"""

import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "python"))
from jarvis import Jarvis


def main():
    client = Jarvis.from_env()
    library = os.environ["JARVIS_TEST_LIBRARY"]
    document = os.environ["JARVIS_TEST_TABLE"]
    assert client.list_knowledge_bases()["records"]
    hits = client.search([library], "金额", strategy={"mode": "KEYWORD"}, filters={"documentIds": [document]})
    assert hits["records"]
    hit = hits["records"][0]
    assert hit["knowledgeBaseId"] == library and hit["documentId"] == document
    chunks = client.get_chunk_context(library, document, hit["chunkId"], window=0)["chunks"]
    assert len(chunks) == 1 and chunks[0]["id"] == hit["chunkId"]
    table = client.query_table(library, document, aggregate="SUM", metric="金额")
    assert float(table["summary"]["total"]["value"]) == 37.5


if __name__ == "__main__":
    main()
