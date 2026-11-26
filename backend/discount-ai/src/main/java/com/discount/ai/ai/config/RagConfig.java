package com.discount.ai.ai.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.ai.rag.preretrieval.query.expansion.MultiQueryExpander;
import org.springframework.ai.rag.preretrieval.query.transformation.CompressionQueryTransformer;
import org.springframework.ai.rag.preretrieval.query.transformation.QueryTransformer;
import org.springframework.ai.rag.preretrieval.query.transformation.RewriteQueryTransformer;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * RAG 检索链装配（见《开发设计文档》7.3.4）。
 *
 * <p>链路构成（对应文档 3.2 时序图 3a–3e）：
 * <pre>
 *   RewriteQueryTransformer       把口语化提问改写成检索友好查询
 *   CompressionQueryTransformer   多轮指代消解（"那它呢" → 带主体的独立查询）
 *   MultiQueryExpander            扩展为 N 个语义变体，分别检索后合并去重
 *   VectorStoreDocumentRetriever  PGvector 检索（阈值 / topK / 元信息过滤）
 *   ContextualQueryAugmenter      把检索结果注入 Prompt（允许空上下文）
 * </pre>
 *
 * <p><b>温度要求</b>：改写类组件内部用 LLM，必须用低温度客户端
 * （{@code cheapChatClientBuilder}，temperature=0.0）。若复用主客户端的高随机性配置，
 * 改写会发散并直接拉低检索命中率。
 *
 * <p><b>条件装配</b>：依赖 {@link VectorStore}，而 VectorStore 又依赖
 * {@link EmbeddingModel}。因此没有 Embedding Provider 时整条 RAG 链不装配，
 * 智能体退化为"纯工具 + 模型自身能力"，应用不会启动失败。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
@ConditionalOnBean(VectorStore.class)
public class RagConfig {

    private final VectorStore vectorStore;
    private final ChatClient.Builder cheapChatClientBuilder;
    private final AiProperties props;

    @Bean
    public Advisor ragAdvisor() {
        AiProperties.Rag rag = props.getRag();

        List<QueryTransformer> transformers = new ArrayList<>();
        if (rag.isRewriteEnabled()) {
            transformers.add(RewriteQueryTransformer.builder()
                    .chatClientBuilder(cheapChatClientBuilder.build().mutate())
                    .build());
            transformers.add(CompressionQueryTransformer.builder()
                    .chatClientBuilder(cheapChatClientBuilder.build().mutate())
                    .build());
        }

        DocumentRetriever retriever = VectorStoreDocumentRetriever.builder()
                .vectorStore(vectorStore)
                .similarityThreshold(rag.getSimilarityThreshold())
                .topK(rag.getTopK())
                .build();

        RetrievalAugmentationAdvisor.Builder builder = RetrievalAugmentationAdvisor.builder()
                .documentRetriever(retriever)
                .queryAugmenter(ContextualQueryAugmenter.builder()
                        // 允许空上下文：知识库未命中时仍让模型用工具与自身能力回答，
                        // 否则会挡住"查商品"这类无需知识库的问题。
                        .allowEmptyContext(true)
                        .build());

        if (!transformers.isEmpty()) {
            builder.queryTransformers(transformers.toArray(new QueryTransformer[0]));
        }
        if (rag.isMultiQueryEnabled()) {
            builder.queryExpander(MultiQueryExpander.builder()
                    .chatClientBuilder(cheapChatClientBuilder.build().mutate())
                    .numberOfQueries(rag.getMultiQueryCount())
                    .includeOriginal(true)
                    .build());
        }

        log.info("RAG 链装配完成: rewrite={} multiQuery={}({}) topK={} threshold={}",
                rag.isRewriteEnabled(), rag.isMultiQueryEnabled(), rag.getMultiQueryCount(),
                rag.getTopK(), rag.getSimilarityThreshold());
        return builder.build();
    }
}
