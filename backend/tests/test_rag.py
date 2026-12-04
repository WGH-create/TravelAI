"""RAG 向量检索测试"""

import pytest
from langchain_core.documents import Document

from app.rag.vectorstore import SimpleVectorStore


@pytest.fixture()
def store(tmp_path):
    from app.rag.embeddings import HashingEmbeddings

    return SimpleVectorStore(
        collection_name="test_spots",
        embedding_function=HashingEmbeddings(256),
        persist_directory=str(tmp_path),
    )


def test_add_and_search(store):
    store.add_documents(
        [
            Document(
                page_content="东京浅草寺，历史悠久的寺庙，适合求签和拍照",
                metadata={"id": "1", "name": "浅草寺", "city": "东京", "rating": 4.7},
            ),
            Document(
                page_content="三亚亚龙湾，海水清澈，适合亲子度假",
                metadata={"id": "2", "name": "亚龙湾", "city": "三亚", "rating": 4.8},
            ),
        ]
    )

    results = store.similarity_search_with_score("东京 寺庙 历史", k=2)
    assert results
    assert results[0][0].metadata["name"] == "浅草寺"


def test_filter(store):
    store.add_documents(
        [
            Document(
                page_content="清水寺 京都 古寺",
                metadata={"id": "3", "name": "清水寺", "city": "京都"},
            ),
            Document(
                page_content="道顿堀 大阪 美食",
                metadata={"id": "4", "name": "道顿堀", "city": "大阪"},
            ),
        ]
    )

    results = store.similarity_search("古寺", k=5, filter={"city": "京都"})
    assert len(results) == 1
    assert results[0].metadata["city"] == "京都"
